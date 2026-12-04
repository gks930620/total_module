package com.businesscard.auth.config;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.endpoint.DefaultAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

/**
 * 웹 카카오 로그인 — 스프링 시큐리티 oauth2Login 설정. 설계 {@code 설계/웹앱_전환_설계.md} §3-4.
 *
 * <p>{@code spring.security.oauth2.client.*} 프로퍼티 대신 빈으로 등록하는 이유: 키가 비어 있으면
 * 스프링 부트 자동 설정이 <b>부팅을 실패</b>시킨다(client-id 필수). 로컬·키를 아직 안 넣은 운영에서도
 * 서버는 떠야 하고, 로그인 버튼만 "아직 설정 안 됨"으로 안내하면 된다.
 *
 * <p>앱 로그인({@code POST /api/auth/kakao} — 앱이 카카오 SDK 로 받은 토큰을 보냄)은 라이브러리 범위 밖이라 그대로다.
 */
@Getter
@Configuration
public class KakaoWebLoginConfig {

    public static final String REGISTRATION_ID = "kakao";

    /** 라이브러리의 시작점 — 여기로 보내면 카카오 동의 화면으로 넘겨 준다. */
    public static final String AUTHORIZATION_BASE_URI = "/oauth2/authorization";
    public static final String AUTHORIZATION_PATH = AUTHORIZATION_BASE_URI + "/" + REGISTRATION_ID;

    /** 카카오가 돌려보내는 주소. 스프링 시큐리티 기본 규칙(/login/oauth2/code/{registrationId}) — doll_gacha 와 같다. */
    public static final String CALLBACK_PATH = "/login/oauth2/code/" + REGISTRATION_ID;

    /** 카카오 개발자센터 REST API 키. 비어 있으면 웹 로그인이 꺼진다(서버는 정상으로 뜬다). */
    @Value("${app.kakao.rest-api-key:}")
    private String restApiKey;

    /** 보안 > Client Secret 을 켰을 때만. 켜 두는 것을 권장한다. */
    @Value("${app.kakao.client-secret:}")
    private String clientSecret;

    @Value("${app.kakao.authorize-uri:https://kauth.kakao.com/oauth/authorize}")
    private String authorizeUri;

    @Value("${app.kakao.token-uri:https://kauth.kakao.com/oauth/token}")
    private String tokenUri;

    @Value("${app.kakao.user-info-uri:https://kapi.kakao.com/v2/user/me}")
    private String userInfoUri;

    /** 비어 있으면 요청 주소로 만든다({baseUrl}). 운영은 APP_PUBLIC_BASE_URL 로 고정 — 카카오 콘솔 등록값과 같아야 한다. */
    @Value("${app.public-base-url:}")
    private String publicBaseUrl;

    public boolean isConfigured() {
        return restApiKey != null && !restApiKey.isBlank();
    }

    @Bean
    public ClientRegistrationRepository clientRegistrationRepository() {
        if (!isConfigured()) {
            return registrationId -> null;
        }
        boolean hasSecret = clientSecret != null && !clientSecret.isBlank();
        ClientRegistration kakao = ClientRegistration.withRegistrationId(REGISTRATION_ID)
                .clientId(restApiKey.trim())
                .clientSecret(hasSecret ? clientSecret.trim() : null)
                // 카카오는 client_secret 을 본문(form)으로 받는다. 시크릿을 안 켰으면 client_id 만 보낸다.
                .clientAuthenticationMethod(hasSecret
                        ? ClientAuthenticationMethod.CLIENT_SECRET_POST
                        : ClientAuthenticationMethod.NONE)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri(redirectUriTemplate())
                // scope 를 보내지 않는다 — 동의항목은 카카오 콘솔 설정을 따른다(앱 로그인과 같은 정보).
                .scope(Collections.emptySet())
                .authorizationUri(authorizeUri)
                .tokenUri(tokenUri)
                .userInfoUri(userInfoUri)
                .userNameAttributeName("id")
                .clientName("Kakao")
                .build();
        return new InMemoryClientRegistrationRepository(kakao);
    }

    /**
     * 시작점 처리. 키가 없으면 null 을 돌려 라이브러리가 건드리지 않게 한다 —
     * 그러면 요청이 {@code KakaoWebLoginController} 까지 와서 "아직 설정 안 됨" 안내로 간다(500 대신).
     */
    @Bean
    public OAuth2AuthorizationRequestResolver kakaoAuthorizationRequestResolver(
            ClientRegistrationRepository clientRegistrationRepository
    ) {
        DefaultOAuth2AuthorizationRequestResolver delegate =
                new DefaultOAuth2AuthorizationRequestResolver(clientRegistrationRepository, AUTHORIZATION_BASE_URI);
        boolean configured = isConfigured();
        return new OAuth2AuthorizationRequestResolver() {
            @Override
            public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
                // 카카오만 쓴다. 다른 id(/oauth2/authorization/google 등)는 라이브러리가 500·스택트레이스를 내므로
                // 지나보내 404 가 되게 한다(QA 2026-12-04).
                if (!configured || !request.getRequestURI().equals(AUTHORIZATION_PATH)) {
                    return null;
                }
                return delegate.resolve(request);
            }

            @Override
            public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String clientRegistrationId) {
                return configured && REGISTRATION_ID.equals(clientRegistrationId)
                        ? delegate.resolve(request, clientRegistrationId)
                        : null;
            }
        };
    }

    /** code → 카카오 토큰 교환. 빈으로 둬서 테스트가 목으로 바꿀 수 있게 한다. */
    @Bean
    public OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> kakaoTokenClient() {
        return new DefaultAuthorizationCodeTokenResponseClient();
    }

    /**
     * 카카오 토큰을 서버에 보관하지 않는다. 로그인 순간에만 쓰고 우리 세션(JWT 쿠키)으로 바꾼다.
     * 기본값(메모리 보관)을 쓰면 로그인할 때마다 서버 메모리에 쌓인다.
     */
    @Bean
    public OAuth2AuthorizedClientRepository kakaoAuthorizedClientRepository() {
        return new OAuth2AuthorizedClientRepository() {
            @Override
            public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(
                    String clientRegistrationId, Authentication principal, HttpServletRequest request) {
                return null;
            }

            @Override
            public void saveAuthorizedClient(
                    OAuth2AuthorizedClient authorizedClient, Authentication principal,
                    HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response) {
            }

            @Override
            public void removeAuthorizedClient(
                    String clientRegistrationId, Authentication principal,
                    HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response) {
            }
        };
    }

    private String redirectUriTemplate() {
        String base = publicBaseUrl == null ? "" : publicBaseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return (base.isEmpty() ? "{baseUrl}" : base) + CALLBACK_PATH;
    }
}
