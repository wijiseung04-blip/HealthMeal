package com.springboot.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 회원가입·로그인 화면: 비회원 접근, 입력 검증(아이디 형식·중복·비밀번호 확인), 로그인 이동 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MemberControllerTest {

	@Autowired MockMvc mvc;

	@Test
	void 비회원은_홈에_접근할_수_있다() throws Exception {
		mvc.perform(get("/")).andExpect(status().isOk());
	}

	@Test
	void 비회원이_회원_전용_페이지에_가면_로그인으로_보낸다() throws Exception {
		mvc.perform(get("/mypage"))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/login"));
	}

	@Test
	@WithMockUser
	void 회원은_마이페이지에_접근할_수_있다() throws Exception {
		mvc.perform(get("/mypage")).andExpect(status().isOk());
	}

	@Test
	void 올바른_가입_요청은_로그인으로_리다이렉트된다() throws Exception {
		mvc.perform(post("/signup").with(csrf())
						.param("username", "newuser").param("name", "새회원")
						.param("password", "password123").param("passwordConfirm", "password123"))
				.andExpect(redirectedUrl("/login?signup"));
	}

	@Test
	void 비밀번호가_다르면_가입_폼으로_돌아온다() throws Exception {
		mvc.perform(post("/signup").with(csrf())
						.param("username", "xuser").param("name", "회원")
						.param("password", "password123").param("passwordConfirm", "different1"))
				.andExpect(status().isOk())
				.andExpect(view().name("signup"))
				.andExpect(model().attributeHasFieldErrors("signupForm", "passwordConfirm"));
	}

	@Test
	void 아이디_형식이_틀리면_가입_폼으로_돌아온다() throws Exception {
		for (String bad : List.of("ab", "User01", "user@test.com", "아이디입니다", "a".repeat(21))) {
			mvc.perform(post("/signup").with(csrf())
							.param("username", bad).param("name", "회원")
							.param("password", "password123").param("passwordConfirm", "password123"))
					.andExpect(view().name("signup"))
					.andExpect(model().attributeHasFieldErrors("signupForm", "username"));
		}
	}

	@Test
	void 가입한_아이디와_비밀번호로_로그인한다() throws Exception {
		mvc.perform(post("/signup").with(csrf())
				.param("username", "loginuser").param("name", "회원")
				.param("password", "password123").param("passwordConfirm", "password123"));

		mvc.perform(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin("/login")
						.user("username", "loginuser").password("password", "password123"))
				.andExpect(org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated().withUsername("loginuser"));
		mvc.perform(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin("/login")
						.user("username", "loginuser").password("password", "wrong-pass"))
				.andExpect(org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated());
	}

	@Test
	void 없는_주소는_404를_반환한다() throws Exception {
		mvc.perform(get("/no-such-page").with(user("u")))
				.andExpect(status().isNotFound());
	}

	@Test
	void 중복_아이디는_사용자_정의_애너테이션으로_막고_오류_메시지는_언어에_따라_바뀐다() throws Exception {
		mvc.perform(post("/signup").with(csrf()).param("username", "dupuser1").param("name", "회원")
				.param("password", "password123").param("passwordConfirm", "password123"));
		// 9장 @UniqueUsername (ConstraintValidator) + 메시지 리소스
		mvc.perform(post("/signup").with(csrf()).param("username", "dupuser1").param("name", "회원")
						.param("password", "password123").param("passwordConfirm", "password123"))
				.andExpect(view().name("signup"))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("이미 사용 중인 아이디입니다.")));
		// 8장 lang=en 이면 영어 메시지, 9장 Validator 인터페이스(비밀번호 확인)도 메시지 리소스에서
		var session = new org.springframework.mock.web.MockHttpSession();
		mvc.perform(get("/signup").param("lang", "en").session(session))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("Create account")));
		mvc.perform(post("/signup").with(csrf()).session(session).param("username", "dupuser1").param("name", "a")
						.param("password", "password123").param("passwordConfirm", "different1"))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("This username is already taken.")))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("Passwords do not match.")));
	}

	@Test
	void 폼에_없는_필드는_바인딩하지_않는다() throws Exception {
		// 6장 @InitBinder setAllowedFields: 알 수 없는 파라미터가 있어도 가입은 정상
		mvc.perform(post("/signup").with(csrf()).param("username", "binduser1").param("name", "회원")
						.param("password", "password123").param("passwordConfirm", "password123").param("role", "ADMIN"))
				.andExpect(redirectedUrl("/login?signup"));
	}

	@Test
	void 로그인하면_헤더와_마이페이지에_가입한_이름이_보이고_아이디는_마우스_설명에_남는다() throws Exception {
		mvc.perform(post("/signup").with(csrf()).param("username", "nameuser1").param("name", "김건강")
						.param("password", "password123").param("passwordConfirm", "password123"))
				.andExpect(redirectedUrl("/login?signup"));
		mvc.perform(get("/mypage").with(user("nameuser1")))
				.andExpect(status().isOk())
				.andExpect(content().string(org.hamcrest.Matchers.containsString("<span>김건강</span>")))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("<h2>김건강</h2>")))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("title=\"아이디: nameuser1\"")))
				.andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(">nameuser1<"))));
	}
}
