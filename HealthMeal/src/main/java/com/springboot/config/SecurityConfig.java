
package com.springboot.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

// 데이터 적재 프로그램(웹 서버 없이 실행)에서는 보안 설정이 필요 없다
/** 
 * 스프링 시큐리티 설정
 * 비회원 허용 경로: 홈, 가입, 로그인, CSS, JS, 이미지,
 * 레시피, 식사 조합, 영양 퀴즈
 * 폼 로그인/로그아웃 및 기존 CSRF 설정 유지
 */
@ConditionalOnWebApplication
@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .authorizeHttpRequests(auth -> auth

                // 비회원 접근 가능: 공통 페이지 및 정적 리소스
            		.requestMatchers(
            			    "/",
            			    "/signup",
            			    "/login",
            			    "/terms",
            			    "/privacy",
            			    "/support",
            			    "/css/**",
            			    "/js/**",
            			    "/images/**",
            			    "/error"
            			).permitAll()

                // 비회원 GET 요청 허용
                .requestMatchers(
                    HttpMethod.GET,
                    "/recipes/**",
                    "/api/recipes/**",
                    "/meals",
                    "/game",
                    "/api/game/**"
                ).permitAll()

                // 관리자 전용
                .requestMatchers("/admin/**").hasRole("ADMIN")

                // 그 외 모든 경로는 로그인한 회원만 접근 가능
                .anyRequest().authenticated()
            )

            // 로그인 설정
            .formLogin(form -> form
                .loginPage("/login")
                .usernameParameter("username")
                .defaultSuccessUrl("/", true)
                .failureUrl("/login?error")
                .permitAll()
            )

            // 로그아웃 설정
            .logout(logout -> logout
                .logoutSuccessUrl("/login?logout")
            );

        return http.build();
    }
}
