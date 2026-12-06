package com.springboot.controller;

import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import com.springboot.domain.Member;
import com.springboot.repository.MemberRepository;

import lombok.RequiredArgsConstructor;

import java.security.Principal;

/** 모든 화면 헤더에서 로그인 여부와 회원 이름을 쓰기 위한 공통 모델 속성 (예외 처리는 exception.CommonException) */
@ControllerAdvice
@RequiredArgsConstructor
public class GlobalModelAttributes {

	private final MemberRepository memberRepository;

	@ModelAttribute("loginId")
	public String loginId(Principal principal) {
		return principal == null ? null : principal.getName();
	}

	/** 화면에 보일 이름: 회원가입 때 넣은 이름, 비어 있으면 아이디 */
	@ModelAttribute("loginName")
	public String loginName(Principal principal) {
		if (principal == null) return null;
		return memberRepository.findByUsername(principal.getName())
				.map(Member::getName)
				.filter(name -> !name.isBlank())
				.orElse(principal.getName());
	}
}
