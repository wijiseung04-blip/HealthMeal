package com.springboot.game;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.security.Principal;
import java.util.Map;

/** 영양 퀴즈 게임 화면과 문제 재료 API (비회원도 사용), 회원별 최고 기록 API. 게임 자체는 브라우저에서 실행된다 */
@Controller
@RequiredArgsConstructor
public class GameController {

	private final GameService gameService;
	private final GameRecordService recordService;

	@GetMapping("/game")
	public String page() {
		return "game";
	}

	/** 잘못된 영양소 이름은 400 (enum 변환 실패) */
	@GetMapping("/api/game/foods")
	@ResponseBody
	public GameService.Deck foods(@RequestParam(name = "nutrient", defaultValue = "SODIUM") GameService.Nutrient nutrient) {
		return gameService.deck(nutrient);
	}

	/** 내 최고 기록. 비회원이면 member=false (브라우저에 저장한 기록을 쓴다) */
	@GetMapping("/api/game/records")
	@ResponseBody
	public Map<String, Object> records(Principal principal) {
		if (principal == null) return Map.of("member", false, "best", Map.of());
		return Map.of("member", true, "best", recordService.best(principal.getName()));
	}

	/** 한 판 점수 제출 (로그인 회원만, CSRF 필요). 나올 수 없는 점수는 400 */
	@PostMapping("/api/game/records")
	@ResponseBody
	public ResponseEntity<GameRecordService.Saved> submit(@RequestParam("nutrient") GameService.Nutrient nutrient,
														  @RequestParam("level") GameRecordService.Level level,
														  @RequestParam("score") int score, Principal principal) {
		try {
			return ResponseEntity.ok(recordService.submit(principal.getName(), nutrient, level, score));
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().build();
		}
	}
}
