package com.springboot.game;

import com.springboot.domain.GameRecord;
import com.springboot.domain.Member;
import com.springboot.repository.GameRecordRepository;
import com.springboot.repository.MemberRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.TreeMap;

/** 회원별 영양 퀴즈 최고 기록. 랭킹은 없고 본인 기록만 보여 준다 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class GameRecordService {

	/** 난이도: 제한 시간(초)과 점수 배율은 nutrition-game.js의 LEVELS와 같다 */
	public enum Level {
		EASY(12, 1.0), NORMAL(10, 1.2), HARD(8, 1.5);

		final int seconds;
		final double multiplier;

		Level(int seconds, double multiplier) {
			this.seconds = seconds;
			this.multiplier = multiplier;
		}

		/** 한 판에서 나올 수 있는 최고 점수: 15문제 모두 시간을 다 남기고 최대 콤보(2배)로 맞힌 경우보다 클 수 없다 */
		int maxScore() {
			return QUESTIONS * (int) Math.round((100 + seconds * 10) * 2.0 * multiplier);
		}
	}

	static final int QUESTIONS = 15;

	public record Saved(int best, boolean newBest) {}

	private final GameRecordRepository recordRepository;
	private final MemberRepository memberRepository;

	/** "SODIUM.NORMAL" → 최고 점수 */
	public Map<String, Integer> best(String username) {
		Map<String, Integer> out = new TreeMap<>();
		for (GameRecord r : recordRepository.findByMemberUsername(username)) out.put(r.getNutrient() + "." + r.getLevel(), r.getBestScore());
		return out;
	}

	/** 점수를 내고 최고 기록이면 저장. 나올 수 없는 점수(음수, 최고 점수 초과)는 거부 */
	@Transactional
	public Saved submit(String username, GameService.Nutrient nutrient, Level level, int score) {
		if (score < 0 || score > level.maxScore()) throw new IllegalArgumentException("점수가 범위를 벗어났습니다.");
		var found = recordRepository.findByMemberUsernameAndNutrientAndLevel(username, nutrient.name(), level.name());
		if (found.isPresent()) {
			boolean better = found.get().offer(score);
			return new Saved(found.get().getBestScore(), better);
		}
		Member member = memberRepository.findByUsername(username).orElseThrow();
		recordRepository.save(new GameRecord(member, nutrient.name(), level.name(), score));
		return new Saved(score, true);
	}
}
