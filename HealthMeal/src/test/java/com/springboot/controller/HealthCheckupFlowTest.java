package com.springboot.controller;

import com.springboot.dto.SignupForm;
import com.springboot.repository.CheckupFileRepository;
import com.springboot.repository.HealthCheckupRepository;
import com.springboot.service.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 검진 전체 흐름: 추출(대기 화면) → 확인 → 암호화 저장 → 판정·목표 → 식사 조합, AI 판독(가짜 판독기), 권한 */
@SpringBootTest
@AutoConfigureMockMvc
class HealthCheckupFlowTest {

	@Autowired MockMvc mvc;
	@Autowired MemberService memberService;
	@Autowired CheckupFileRepository fileRepository;
	@Autowired HealthCheckupRepository checkupRepository;
	@Autowired JdbcTemplate jdbc;
	@org.springframework.test.context.bean.override.mockito.MockitoBean com.springboot.checkup.CheckupVision vision;

	private String newMember() {
		SignupForm f = new SignupForm();
		f.setUsername("u" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
		f.setName("회원");
		f.setPassword("password123");
		f.setPasswordConfirm("password123");
		memberService.signup(f);
		return f.getUsername();
	}

	private Long upload(String username) throws Exception {
		byte[] pdf = Files.readAllBytes(Path.of("src/test/resources/checkup-sample.pdf"));
		mvc.perform(multipart("/mypage/checkups").file(new MockMultipartFile("file", "검진.pdf", "application/pdf", pdf)).with(csrf()).with(user(username)));
		return fileRepository.findByMemberUsernameOrderByUploadedAtDesc(username).getFirst().getId();
	}

	@Test
	void PDF에서_추출하고_확인한_수치를_암호화해_저장하고_목표를_추천한다() throws Exception {
		String username = newMember();
		Long fileId = upload(username);

		// 추출 결과가 폼에 채워진다
		mvc.perform(get("/mypage/health/new").param("fileId", fileId.toString()).with(user(username)))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("13개 항목을 찾았습니다")))
				.andExpect(content().string(containsString("value=\"138\"")))
				.andExpect(content().string(containsString("value=\"2026-10-15\"")));

		// 사용자가 혈당 하나를 고쳐서 저장
		var result = mvc.perform(post("/mypage/health").with(csrf()).with(user(username))
						.param("fileId", fileId.toString()).param("sex", "M")
						.param("values[SYSTOLIC_BP]", "138").param("extracted[SYSTOLIC_BP]", "138")
						.param("values[DIASTOLIC_BP]", "88").param("extracted[DIASTOLIC_BP]", "88")
						.param("values[FASTING_GLUCOSE]", "106").param("extracted[FASTING_GLUCOSE]", "104")
						.param("values[TRIGLYCERIDE]", "178").param("extracted[TRIGLYCERIDE]", "178"))
				.andExpect(status().is3xxRedirection())
				.andReturn();
		String location = result.getResponse().getRedirectedUrl();

		mvc.perform(get(location).with(user(username)))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("저나트륨")))
				.andExpect(content().string(containsString("정상보다 높은 경계 범위")))
				.andExpect(content().string(containsString("추출 후 수정")))
				.andExpect(content().string(containsString("/recipes?goal=LOW_SODIUM")));

		// DB에는 암호문만 있다
		var stored = jdbc.queryForList("SELECT value_encrypted FROM checkup_values", String.class);
		assertThat(stored).isNotEmpty().allSatisfy(v -> assertThat(v).startsWith("v1:").doesNotContain("138"));
	}

	@Test
	void PDF_수치_읽기는_대기_화면에서_게임을_하며_기다리고_끝나면_확인_폼으로_간다() throws Exception {
		String username = newMember();
		Long fileId = upload(username);
		mvc.perform(get("/mypage").with(user(username)))
				.andExpect(content().string(containsString("/mypage/health/extract?fileId=" + fileId)));

		// 처음 누르면 백그라운드로 읽기 시작: 대기 화면(게임 + 진행 상황) 또는 이미 끝났으면 바로 확인 폼
		mvc.perform(get("/mypage/health/extract").param("fileId", fileId.toString()).with(user(username)))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("/mypage/health/extract/status?fileId=" + fileId)))
				.andExpect(content().string(containsString("/mypage/health/new?fileId=" + fileId)))
				.andExpect(content().string(containsString("id=\"game\"")))
				.andExpect(content().string(containsString("/js/nutrition-game.js")))
				.andExpect(content().string(containsString("검진 결과 PDF에서 수치를 읽고 있습니다")))
				.andExpect(content().string(containsString("게임 끝내고 결과 보기")));
		String state = "";
		for (int i = 0; i < 50 && !state.contains("DONE"); i++) {
			state = mvc.perform(get("/mypage/health/extract/status").param("fileId", fileId.toString()).with(user(username)))
					.andReturn().getResponse().getContentAsString();
			if (!state.contains("DONE")) Thread.sleep(100);
		}
		assertThat(state).contains("\"state\":\"DONE\"");
		// 끝난 뒤 다시 눌러도 자동으로 넘어가지 않고 대기 화면(버튼으로 결과), 폼에는 읽은 값
		mvc.perform(get("/mypage/health/extract").param("fileId", fileId.toString()).with(user(username)))
				.andExpect(status().isOk()).andExpect(content().string(containsString("결과 보기")));
		mvc.perform(get("/mypage/health/new").param("fileId", fileId.toString()).with(user(username)))
				.andExpect(content().string(containsString("13개 항목을 찾았습니다")))
				.andExpect(content().string(containsString("value=\"138\"")));
		// 다른 회원은 상태도 볼 수 없다
		String other = newMember();
		mvc.perform(get("/mypage/health/extract/status").param("fileId", fileId.toString()).with(user(other))).andExpect(status().isNotFound());
		mvc.perform(get("/mypage/health/extract").param("fileId", fileId.toString()).with(user(other))).andExpect(status().isNotFound());
	}

	@Test
	void 잘못된_값은_저장하지_않고_다시_입력받는다() throws Exception {
		String username = newMember();
		long before = checkupRepository.count();
		mvc.perform(post("/mypage/health").with(csrf()).with(user(username)).param("sex", "M").param("values[FASTING_GLUCOSE]", "abc"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("숫자로 입력하세요")));
		mvc.perform(post("/mypage/health").with(csrf()).with(user(username)).param("sex", "M").param("values[SYSTOLIC_BP]", "999"))
				.andExpect(content().string(containsString("60~260")));
		mvc.perform(post("/mypage/health").with(csrf()).with(user(username)).param("sex", "M"))
				.andExpect(content().string(containsString("하나 이상")));
		assertThat(checkupRepository.count()).isEqualTo(before);
	}

	@Test
	void 다른_회원의_검진_결과와_파일은_볼_수_없다() throws Exception {
		String owner = newMember();
		String other = newMember();
		Long fileId = upload(owner);
		String location = mvc.perform(post("/mypage/health").with(csrf()).with(user(owner)).param("sex", "F").param("values[BMI]", "22"))
				.andReturn().getResponse().getRedirectedUrl();

		mvc.perform(get(location).with(user(other))).andExpect(status().isNotFound());
		mvc.perform(get("/mypage/health/new").param("fileId", fileId.toString()).with(user(other))).andExpect(status().isNotFound());
		mvc.perform(get(location)).andExpect(status().is3xxRedirection()); // 비회원 → 로그인
	}

	@Test
	void PDF를_지워도_확인한_수치는_남는다() throws Exception {
		String username = newMember();
		Long fileId = upload(username);
		String location = mvc.perform(post("/mypage/health").with(csrf()).with(user(username)).param("fileId", fileId.toString())
				.param("sex", "M").param("values[BMI]", "26.7").param("extracted[BMI]", "26.7")).andReturn().getResponse().getRedirectedUrl();

		mvc.perform(post("/mypage/checkups/" + fileId + "/delete").with(csrf()).with(user(username)));
		mvc.perform(get(location).with(user(username)))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("저칼로리")));
	}

	@Test
	void 프로필과_검진으로_목표를_만들고_직접_고친_목표는_유지하며_식사_조합에_적용한다() throws Exception {
		String username = newMember();
		mvc.perform(post("/mypage/profile").with(csrf()).with(user(username))
						.param("birthYear", String.valueOf(java.time.Year.now().getValue() - 30)).param("sex", "M")
						.param("heightCm", "175").param("weightKg", "80").param("activity", "LOW_ACTIVE"))
				.andExpect(redirectedUrl("/mypage/profile"));
		mvc.perform(get("/mypage/goals").with(user(username)))
				.andExpect(content().string(containsString("2,840 kcal")))
				.andExpect(content().string(containsString("의료 기준이 아닙니다")));

		// 검진을 저장하면 목표가 자동으로 만들어진다: 혈압 → 나트륨 주목표, 비만 → 열량·단백질
		mvc.perform(post("/mypage/health").with(csrf()).with(user(username)).param("sex", "M")
				.param("values[SYSTOLIC_BP]", "138").param("values[BMI]", "26.7"));
		mvc.perform(get("/mypage/goals").with(user(username)))
				.andExpect(content().string(containsString("혈압이 기준 이상")))
				.andExpect(content().string(containsString("2,000 mg 이하")))
				.andExpect(content().string(containsString("2,340 kcal 이하")));

		// 직접 고친 나트륨 목표는 다시 만들어도 유지된다
		mvc.perform(post("/mypage/goals").with(csrf()).with(user(username))
				.param("nutrient", "나트륨").param("type", "MAX").param("max", "1800").param("priority", "1"));
		mvc.perform(post("/mypage/goals/regenerate").with(csrf()).with(user(username)));
		var goals = jdbc.queryForList("""
				SELECT g.nutrient, g.max_value, g.source FROM nutrition_goal_items g JOIN users u ON u.id = g.member_id
				WHERE u.username = ? ORDER BY g.priority""", username);
		assertThat(goals.getFirst()).containsEntry("NUTRIENT", "나트륨").containsEntry("MAX_VALUE", 1800.0).containsEntry("SOURCE", "USER");
		assertThat(goals).extracting(m -> m.get("NUTRIENT")).contains("에너지", "단백질");

		// 수정: 목록의 수정 버튼(?edit=id) → 폼에 값이 채워지고, 영양소를 바꿔 저장하면 원래 목표는 없어진다
		Long sodiumId = jdbc.queryForObject("""
				SELECT g.id FROM nutrition_goal_items g JOIN users u ON u.id = g.member_id WHERE u.username = ? AND g.nutrient = '나트륨'""",
				Long.class, username);
		mvc.perform(get("/mypage/goals").param("edit", String.valueOf(sodiumId)).with(user(username)))
				.andExpect(content().string(containsString("href=\"/mypage/goals?edit=" + sodiumId + "#goal-edit\"")))
				.andExpect(content().string(containsString("name=\"id\" value=\"" + sodiumId + "\"")))
				.andExpect(content().string(containsString("value=\"1800.0\"")))
				.andExpect(content().string(containsString("나트륨 목표를 고치는 중입니다")));
		mvc.perform(post("/mypage/goals").with(csrf()).with(user(username)).param("id", String.valueOf(sodiumId))
				.param("nutrient", "나트륨").param("type", "MAX").param("max", "1700").param("priority", "1"));
		assertThat(jdbc.queryForObject("""
				SELECT g.max_value FROM nutrition_goal_items g JOIN users u ON u.id = g.member_id WHERE u.username = ? AND g.nutrient = '나트륨'""",
				Double.class, username)).isEqualTo(1700.0);
		// 다른 회원의 목표 id를 보내도 그 목표는 지워지지 않는다
		String other = newMember();
		mvc.perform(post("/mypage/goals").with(csrf()).with(user(other)).param("id", String.valueOf(sodiumId))
				.param("nutrient", "당류").param("type", "MAX").param("max", "40").param("priority", "1"));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM nutrition_goal_items g JOIN users u ON u.id = g.member_id WHERE u.username = ? AND g.nutrient = '나트륨'",
				Integer.class, username)).isEqualTo(1);
		mvc.perform(post("/mypage/goals").with(csrf()).with(user(username))
				.param("nutrient", "나트륨").param("type", "MAX").param("max", "1800").param("priority", "1"));

		// 잘못된 값은 저장하지 않는다
		mvc.perform(post("/mypage/goals").with(csrf()).with(user(username))
						.param("nutrient", "탄수화물").param("type", "RANGE").param("min", "300").param("max", "200"))
				.andExpect(flash().attribute("error", "범위의 아래값이 위값보다 작아야 합니다."));

		// 식사 조합: 한 끼 기준 = 하루 목표 ÷ 3 (나트륨 1,800 → 600mg, 열량 상한 2,340 → 780kcal), 주목표 저나트륨
		mvc.perform(get("/meals").with(user(username)))
				.andExpect(content().string(containsString("내 영양 목표")))
				.andExpect(content().string(containsString("600 mg 이하")))
				.andExpect(content().string(containsString("~780 kcal")))
				.andExpect(content().string(containsString("<option value=\"LOW_SODIUM\" selected=\"selected\">")));
	}

	@Test
	void 결과표_사진은_동의하면_AI로_읽고_확인한_값을_AI_판독으로_저장한다() throws Exception {
		String username = newMember();
		byte[] jpg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0, 1};
		mvc.perform(multipart("/mypage/checkups").file(new MockMultipartFile("file", "검진표.jpg", "image/jpeg", jpg)).with(csrf()).with(user(username)))
				.andExpect(flash().attribute("message", "건강검진 결과를 올렸습니다."));
		Long fileId = fileRepository.findByMemberUsernameOrderByUploadedAtDesc(username).getFirst().getId();
		mvc.perform(get("/mypage/checkups/" + fileId + "/file").with(user(username)))
				.andExpect(status().isOk()).andExpect(header().string("Content-Type", "image/jpeg"));

		org.mockito.Mockito.when(vision.available()).thenReturn(true);
		var item = com.springboot.checkup.TestItem.FASTING_GLUCOSE;
		org.mockito.Mockito.when(vision.read(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("image/jpeg")))
				.thenReturn(new com.springboot.checkup.CheckupExtractor.Result(true,
						java.util.Map.of(item, new com.springboot.checkup.CheckupExtractor.Extracted(item, 112, "공복혈당 112")),
						java.time.LocalDate.of(2026, 10, 1)));

		// 그냥 열면 AI로 보내지 않고 동의 화면만
		mvc.perform(get("/mypage/health/new").param("fileId", fileId.toString()).with(user(username)))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("AI로 수치 읽기")))
				.andExpect(content().string(containsString("Google Gemini")))
				.andExpect(content().string(containsString("AI가 결과표를 읽고 있습니다"))); // 누르면 뜨는 대기 화면
		org.mockito.Mockito.verify(vision, org.mockito.Mockito.never()).read(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
		// 동의 없이 누르면 보내지 않는다
		mvc.perform(post("/mypage/health/ai").with(csrf()).with(user(username)).param("fileId", fileId.toString()))
				.andExpect(status().isOk()).andExpect(content().string(containsString("AI로 수치 읽기")));
		org.mockito.Mockito.verify(vision, org.mockito.Mockito.never()).read(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());

		// 동의하면 백그라운드 판독을 시작하고 대기 화면으로
		mvc.perform(post("/mypage/health/ai").with(csrf()).with(user(username)).param("fileId", fileId.toString()).param("consent", "yes"))
				.andExpect(redirectedUrl("/mypage/health/ai/wait?fileId=" + fileId));
		mvc.perform(get("/mypage/health/ai/wait").param("fileId", fileId.toString()).with(user(username)))
				.andExpect(status().isOk()).andExpect(content().string(containsString("/mypage/health/ai/status?fileId=")))
				// 기다리는 동안 하는 영양 퀴즈 게임과, 끝나면 게임을 끝내고 결과로 가는 버튼
				.andExpect(content().string(containsString("/js/nutrition-game.js")))
				.andExpect(content().string(containsString("id=\"game\"")))
				.andExpect(content().string(containsString("게임 끝내고 결과 보기")));
		String state = "";
		for (int i = 0; i < 50 && !state.contains("DONE"); i++) {
			Thread.sleep(100);
			state = mvc.perform(get("/mypage/health/ai/status").param("fileId", fileId.toString()).with(user(username)))
					.andReturn().getResponse().getContentAsString();
		}
		org.assertj.core.api.Assertions.assertThat(state).contains("\"state\":\"DONE\"");
		mvc.perform(get("/mypage/health/new").param("fileId", fileId.toString()).param("ai", "true").with(user(username)))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("AI가 1개 항목을 읽었습니다")))
				.andExpect(content().string(containsString("value=\"112\"")))
				.andExpect(content().string(containsString("value=\"2026-10-01\"")))
				.andExpect(content().string(containsString("value=\"AI\"")));
		// 다시 눌러도 같은 파일은 저장해 둔 판독 결과를 쓰고 Gemini로 다시 보내지 않는다 (무료 한도 절약)
		mvc.perform(post("/mypage/health/ai").with(csrf()).with(user(username)).param("fileId", fileId.toString()).param("consent", "yes"))
				.andExpect(redirectedUrl("/mypage/health/ai/wait?fileId=" + fileId));
		org.mockito.Mockito.verify(vision, org.mockito.Mockito.times(1)).read(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
		// 다른 회원은 남의 파일 상태를 볼 수 없다
		mvc.perform(get("/mypage/health/ai/status").param("fileId", fileId.toString()).with(user(newMember()))).andExpect(status().isNotFound());

		String location = mvc.perform(post("/mypage/health").with(csrf()).with(user(username)).param("fileId", fileId.toString())
						.param("sex", "M").param("extractMethod", "AI").param("values[FASTING_GLUCOSE]", "112").param("extracted[FASTING_GLUCOSE]", "112"))
				.andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
		mvc.perform(get(location).with(user(username))).andExpect(content().string(containsString("AI 판독")));

		// 다른 회원은 남의 파일을 AI로 보낼 수 없다
		mvc.perform(post("/mypage/health/ai").with(csrf()).with(user(newMember())).param("fileId", fileId.toString()).param("consent", "yes"))
				.andExpect(status().isNotFound());
	}

	@Test
	void 프로필과_검진이_없는_회원도_식사_조합을_본다() throws Exception {
		String username = newMember();
		for (String situation : new String[]{"CONVENIENCE", "EATING_OUT", "HOME"}) {
			mvc.perform(get("/meals").param("situation", situation).with(user(username))).andExpect(status().isOk());
		}
	}

	@Test
	void 혈당이_높으면_저당_목표를_만들고_식사_조합과_레시피_조절에_쓴다() throws Exception {
		String username = newMember();
		String location = mvc.perform(post("/mypage/health").with(csrf()).with(user(username)).param("sex", "F")
						.param("values[FASTING_GLUCOSE]", "112").param("values[HBA1C]", "6.0"))
				.andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
		mvc.perform(get(location).with(user(username)))
				.andExpect(content().string(containsString("당뇨병 전단계")))
				.andExpect(content().string(containsString("저당")))
				.andExpect(content().string(containsString("/recipes?goal=LOW_SUGAR")));
		// 프로필이 없어도 하루 2,000kcal 기준으로 당류·탄수화물 목표
		mvc.perform(get("/mypage/goals").with(user(username)))
				.andExpect(content().string(containsString("50 g 이하")))
				.andExpect(content().string(containsString("250~300 g")))
				.andExpect(content().string(containsString("2,000kcal 기준")));
		// 식사 조합은 저당이 기본 목표, 한 끼 당류 15g 이하
		mvc.perform(get("/meals").with(user(username)))
				.andExpect(content().string(containsString("<option value=\"LOW_SUGAR\" selected=\"selected\">")))
				.andExpect(content().string(containsString("15 g 이하")));
	}

	@Test
	void 저장한_프로필은_다른_화면에_다녀와도_마이페이지와_프로필_화면에_남는다() throws Exception {
		String username = newMember();
		mvc.perform(get("/mypage").with(user(username))).andExpect(content().string(containsString("아직 프로필이 없습니다")));
		mvc.perform(post("/mypage/profile").with(csrf()).with(user(username))
				.param("birthYear", "1995").param("sex", "F").param("heightCm", "162.5").param("weightKg", "55").param("activity", "LOW_ACTIVE")
				.param("excludedFoods", "새우"));
		mvc.perform(get("/meals").with(user(username))).andExpect(status().isOk());
		mvc.perform(get("/mypage").with(user(username)))
				.andExpect(content().string(containsString("1995년생")))
				.andExpect(content().string(containsString("162.5cm")))
				.andExpect(content().string(containsString("저활동적")))
				.andExpect(content().string(containsString("kcal")))
				.andExpect(content().string(containsString("빼는 식품: 새우")))
				.andExpect(content().string(containsString("프로필 수정")))
				.andExpect(content().string(org.hamcrest.Matchers.not(containsString("아직 프로필이 없습니다"))));
		mvc.perform(get("/mypage/profile").with(user(username)))
				.andExpect(content().string(containsString("value=\"1995\"")))
				.andExpect(content().string(containsString("<option value=\"F\" selected=\"selected\">")))
				.andExpect(content().string(containsString("value=\"새우\"")));
	}
}
