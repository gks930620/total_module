package com.businesscard.auth.controller;

import com.businesscard.auth.config.KakaoWebLoginConfig;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 웹 카카오 로그인의 입구. 설계 {@code 설계/웹앱_전환_설계.md} §3-4.
 *
 * <pre>
 *  로그인 버튼 /api/auth/kakao/authorize
 *    └ 설정됨   → /oauth2/authorization/kakao  (스프링 시큐리티 oauth2Login → 카카오 동의 화면)
 *    └ 키 없음  → /?login_error=not_configured
 *  카카오 → /login/oauth2/code/kakao             (스프링 시큐리티가 state 대조·토큰 교환,
 *                                                  이후 KakaoOAuth2UserService·KakaoLoginHandlers)
 * </pre>
 *
 * <p>OAuth 처리 자체는 라이브러리가 한다(2026-12, 직접 구현에서 교체). 여기는 "키가 없을 때"의 안내만 맡는다.
 * 웹앱의 로그인 버튼 주소는 바뀌지 않았다.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class KakaoWebLoginController {

    private final KakaoWebLoginConfig kakaoWebLoginConfig;

    @GetMapping("/api/auth/kakao/authorize")
    public ResponseEntity<Void> authorize() {
        if (!kakaoWebLoginConfig.isConfigured()) {
            log.warn("웹 카카오 로그인 미설정 — APP_KAKAO_REST_API_KEY 를 넣어야 한다");
            return toLogin("not_configured");
        }
        return redirect(KakaoWebLoginConfig.AUTHORIZATION_PATH);
    }

    /**
     * 키가 없으면 라이브러리가 이 주소를 그냥 지나보낸다(KakaoWebLoginConfig 의 resolver).
     * 그때만 여기 닿는다 — 500 이 아니라 같은 안내로.
     */
    @GetMapping(KakaoWebLoginConfig.AUTHORIZATION_PATH)
    public ResponseEntity<Void> notConfigured() {
        return toLogin("not_configured");
    }

    private ResponseEntity<Void> toLogin(String reason) {
        return redirect("/?login_error=" + reason);
    }

    private ResponseEntity<Void> redirect(String location) {
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(location)).build();
    }
}
