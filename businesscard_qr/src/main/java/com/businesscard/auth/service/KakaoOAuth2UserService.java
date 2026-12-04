package com.businesscard.auth.service;

import com.businesscard.auth.dto.AuthTokenResponse;
import com.businesscard.auth.support.KakaoLoginUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;

/**
 * 라이브러리가 받아 온 카카오 토큰 → 우리 로그인.
 *
 * <p>사용자 정보 조회를 라이브러리 기본({@code DefaultOAuth2UserService})에 맡기지 않고
 * {@link AuthService#loginWithKakaoAccessToken} 으로 넘긴다. 앱 로그인과 <b>완전히 같은 길</b>이라
 * 토큰 출처 검증(다른 카카오 앱 토큰 차단)·사용자 동기화 규칙이 채널마다 갈라지지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KakaoOAuth2UserService implements OAuth2UserService<OAuth2UserRequest, OAuth2User> {

    public static final String LOGIN_FAILED = "kakao_login_failed";

    private final AuthService authService;

    @Override
    public OAuth2User loadUser(OAuth2UserRequest userRequest) {
        try {
            AuthTokenResponse tokens = authService.loginWithKakaoAccessToken(
                    userRequest.getAccessToken().getTokenValue());
            return new KakaoLoginUser(tokens);
        } catch (RuntimeException e) {
            // 토큰이 섞일 수 있어 메시지는 남기지 않는다.
            log.warn("웹 카카오 로그인 실패: {}", e.getClass().getSimpleName());
            throw new OAuth2AuthenticationException(new OAuth2Error(LOGIN_FAILED), e);
        }
    }
}
