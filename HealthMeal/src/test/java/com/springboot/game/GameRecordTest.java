package com.springboot.game;

import com.springboot.dto.SignupForm;
import com.springboot.service.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 영양 퀴즈 최고 기록: 회원별 저장, 더 높은 점수만 갱신, 나올 수 없는 점수 거부, 비회원은 서버에 저장하지 않음 */
@SpringBootTest
@AutoConfigureMockMvc
class GameRecordTest {

	@Autowired MockMvc mvc;
	@Autowired MemberService memberService;

	private String newMember() {
		SignupForm f = new SignupForm();
		f.setUsername("g" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
		f.setName("퀴즈");
		f.setPassword("password123");
		f.setPasswordConfirm("password123");
		memberService.signup(f);
		return f.getUsername();
	}

	@Test
	void 비회원은_서버_기록이_없고_저장할_수_없다() throws Exception {
		mvc.perform(get("/api/game/records")).andExpect(status().isOk()).andExpect(jsonPath("$.member").value(false));
		mvc.perform(post("/api/game/records").with(csrf()).param("nutrient", "SODIUM").param("level", "NORMAL").param("score", "1000"))
				.andExpect(status().is3xxRedirection());
	}

	@Test
	void 회원은_영양소_난이도별_최고_기록만_저장된다() throws Exception {
		String a = newMember(), b = newMember();
		mvc.perform(post("/api/game/records").with(csrf()).with(user(a)).param("nutrient", "SODIUM").param("level", "NORMAL").param("score", "1500"))
				.andExpect(jsonPath("$.best").value(1500)).andExpect(jsonPath("$.newBest").value(true));
		mvc.perform(post("/api/game/records").with(csrf()).with(user(a)).param("nutrient", "SODIUM").param("level", "NORMAL").param("score", "900"))
				.andExpect(jsonPath("$.best").value(1500)).andExpect(jsonPath("$.newBest").value(false));
		mvc.perform(post("/api/game/records").with(csrf()).with(user(a)).param("nutrient", "SUGAR").param("level", "HARD").param("score", "2000"));
		mvc.perform(get("/api/game/records").with(user(a)))
				.andExpect(jsonPath("$.member").value(true))
				.andExpect(jsonPath("$.best['SODIUM.NORMAL']").value(1500))
				.andExpect(jsonPath("$.best['SUGAR.HARD']").value(2000));
		// 다른 회원에게는 보이지 않는다
		mvc.perform(get("/api/game/records").with(user(b))).andExpect(jsonPath("$.best").isEmpty());
	}

	@Test
	void 나올_수_없는_점수와_CSRF_없는_요청은_거부한다() throws Exception {
		String a = newMember();
		// NORMAL 최고: 15문제 × round((100 + 10초 × 10) × 2 × 1.2) = 7,200
		mvc.perform(post("/api/game/records").with(csrf()).with(user(a)).param("nutrient", "SODIUM").param("level", "NORMAL").param("score", "7201"))
				.andExpect(status().isBadRequest());
		mvc.perform(post("/api/game/records").with(csrf()).with(user(a)).param("nutrient", "SODIUM").param("level", "NORMAL").param("score", "-1"))
				.andExpect(status().isBadRequest());
		mvc.perform(post("/api/game/records").with(csrf()).with(user(a)).param("nutrient", "SODIUM").param("level", "NORMAL").param("score", "7200"))
				.andExpect(status().isOk());
		mvc.perform(post("/api/game/records").with(user(a)).param("nutrient", "SODIUM").param("level", "NORMAL").param("score", "100"))
				.andExpect(status().isForbidden());
	}
}
