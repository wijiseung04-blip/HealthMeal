package com.springboot.service;

import com.springboot.checkup.CheckupExtractor;
import com.springboot.service.HealthCheckupService.AiState;
import com.springboot.service.HealthCheckupService.AiStatus;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 검진 파일 읽기를 화면 요청과 분리해 백그라운드에서 돌리는 작업 묶음 (PDF 수치 읽기, 사진 AI 판독이 같은 규칙을 쓴다).
 * - 회원마다 작업 하나: 새로 시작하면 그 회원의 이전 작업 기록을 바꾼다
 * - 성공한 결과는 파일별로 30분간 메모리에만 둔다 (다시 눌러도 다시 읽지 않음, DB·로그에는 수치를 남기지 않음)
 * - 화면(대기 화면)은 status()로 진행 상태만 묻는다
 */
@Slf4j
final class CheckupJobs {

	static final Duration CACHE_TTL = Duration.ofMinutes(30);

	/** 작업 본문: 파일을 읽어 결과를 돌려준다 */
	interface Work {
		CheckupExtractor.Result run() throws Exception;
	}

	/** 실패 원인 → 회원에게 보여 줄 문장 (원인 기록도 여기서) */
	interface OnError {
		String message(Exception e);
	}

	static final class Job {
		final Long fileId;
		final Instant started = Instant.now();
		volatile AiState state = AiState.RUNNING;
		volatile String error;

		Job(Long fileId) {
			this.fileId = fileId;
		}

		boolean isFor(Long id) {
			return fileId.equals(id);
		}

		long seconds() {
			return Duration.between(started, Instant.now()).toSeconds();
		}

		AiStatus status() {
			return new AiStatus(state, seconds(), error);
		}
	}

	private record Cached(CheckupExtractor.Result result, Instant at) {
	}

	private final String label;
	private final ExecutorService executor;
	private final Map<String, Job> jobs = new ConcurrentHashMap<>();
	private final Map<Long, Cached> cache = new ConcurrentHashMap<>();

	/** label: 로그 이름, threads: 동시에 돌릴 작업 수 */
	CheckupJobs(String label, String threadName, int threads) {
		this.label = label;
		this.executor = Executors.newFixedThreadPool(threads, r -> {
			Thread t = new Thread(r, threadName);
			t.setDaemon(true);
			return t;
		});
	}

	/** 끝난 결과 (30분이 지난 것은 지운다) */
	Optional<CheckupExtractor.Result> result(Long fileId) {
		cache.values().removeIf(c -> c.at().plus(CACHE_TTL).isBefore(Instant.now()));
		return Optional.ofNullable(cache.get(fileId)).map(Cached::result);
	}

	/** 이 회원의 현재 작업 (없으면 empty) */
	Optional<Job> job(String username) {
		return Optional.ofNullable(jobs.get(username));
	}

	/** 진행 상태: 결과가 있으면 DONE, 이 파일의 작업이 없으면 NONE */
	AiStatus status(String username, Long fileId) {
		if (result(fileId).isPresent()) return new AiStatus(AiState.DONE, 0, null);
		Job job = jobs.get(username);
		if (job == null || !job.isFor(fileId)) return new AiStatus(AiState.NONE, 0, null);
		return job.status();
	}

	/** 이 파일의 작업이 실패했으면 그 안내 문장을 꺼내고 기록을 지운다 (다음에 다시 시도할 수 있게) */
	Optional<String> takeFailure(String username, Long fileId) {
		Job job = jobs.get(username);
		if (job == null || !job.isFor(fileId) || job.state != AiState.FAILED) return Optional.empty();
		jobs.remove(username, job);
		return Optional.ofNullable(job.error);
	}

	/** 백그라운드로 시작하고 지금 상태를 돌려준다 */
	AiStatus start(String username, Long fileId, Work work, OnError onError) {
		Job job = new Job(fileId);
		jobs.put(username, job);
		executor.submit(() -> {
			try {
				CheckupExtractor.Result r = work.run();
				cache.put(fileId, new Cached(r, Instant.now()));
				job.state = AiState.DONE;
				log.info("{}: fileId={}, 항목 {}개, {}초", label, fileId, r.values().size(), job.seconds()); // 수치는 기록하지 않는다
			} catch (Exception e) {
				if (e instanceof InterruptedException) Thread.currentThread().interrupt();
				job.error = onError.message(e);
				job.state = AiState.FAILED;
			}
		});
		return job.status();
	}

	void shutdown() {
		executor.shutdownNow();
	}
}
