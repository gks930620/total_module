package com.businesscard.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.businesscard.auth.dto.AuthTokenResponse;
import com.businesscard.auth.service.AuthService;
import com.businesscard.common.exception.UnauthorizedException;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 웹 카카오 로그인 — 스프링 시큐리티 oauth2Login 으로 처리한다. 설계 {@code 설계/웹앱_전환_설계.md} §3-4.
 *
 * <pre>
 * 로그인 버튼 /api/auth/kakao/authorize
 *   → /oauth2/authorization/kakao (라이브러리) → 카카오 동의 화면
 *   → /login/oauth2/code/kakao (라이브러리: state 대조·code→토큰 교환)
 *   → 카카오 토큰으로 우리 로그인(AuthService, 앱 로그인과 같은 길) → 세션 쿠키 → /cards
 * </pre>
 *
 * <p>브라우저에는 키도 토큰도 나가지 않는다. 카카오와의 토큰 교환은 목으로 바꾼다
 * ({@link OAuth2AccessTokenResponseClient}).
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "file.upload-dir=build/test-uploads-kakao-web",
        "app.jwt.secret=test-jwt-secret-key-at-least-32-characters-long",
        "app.cookie.secure=true",
        "app.kakao.rest-api-key=test-rest-api-key",
        "app.public-base-url=https://card.example.com"
})
class KakaoWebLoginApiIntegrationTest {

    private static final String STATE_COOKIE = "bq_oauth_state";
    /** 스프링 시큐리티 기본 규칙(/login/oauth2/code/{registrationId}) — 카카오 콘솔에 이 값을 등록한다. */
    private static final String CALLBACK = "https://card.example.com/login/oauth2/code/kakao";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private AuthService authService;

    @MockBean
    private OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> kakaoTokenClient;

    // ─────────────────────────── 시작 ───────────────────────────

    @Test
    void loginButton_handsOverToSpringSecurity() throws Exception {
        // 웹앱의 로그인 버튼 주소는 그대로다 — 설정이 됐으면 라이브러리의 시작점으로 넘긴다.
        mockMvc.perform(get("/api/auth/kakao/authorize"))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "/oauth2/authorization/kakao"));
    }

    @Test
    void authorization_redirectsToKakaoWithStateAndRegisteredRedirectUri() throws Exception {
        MvcResult result = mockMvc.perform(get("/oauth2/authorization/kakao"))
                .andExpect(status().isFound())
                .andReturn();

        URI location = URI.create(result.getResponse().getHeader(HttpHeaders.LOCATION));
        assertThat(location.getHost()).isEqualTo("kauth.kakao.com");
        assertThat(location.getPath()).isEqualTo("/oauth/authorize");

        Map<String, List<String>> query = UriComponentsBuilder.fromUri(location).build().getQueryParams();
        assertThat(query.get("client_id")).containsExactly("test-rest-api-key");
        assertThat(query.get("response_type")).containsExactly("code");
        // 카카오 콘솔에 등록한 값과 글자 하나까지 같아야 한다 — 공개 base URL 로 만든다.
        assertThat(decode(query.get("redirect_uri").get(0))).isEqualTo(CALLBACK);
        assertThat(decode(query.get("state").get(0))).hasSizeGreaterThanOrEqualTo(32);
        assertThat(result.getResponse().getCookie(STATE_COOKIE)).isNotNull();
    }

    @Test
    void authorization_stateCookieIsLax_notStrict() throws Exception {
        // ⚠️ 핵심 회귀 방지. 카카오 → 우리 콜백은 **교차 사이트** 최상위 이동이다.
        // Strict 면 브라우저가 이 쿠키를 콜백에 싣지 않아 state 대조가 항상 실패하고,
        // 로그인이 100% 깨진다. 테스트(MockMvc)는 SameSite 를 무시하므로 헤더 문자열로 직접 확인한다.
        // 서버 메모리(세션)가 아니라 쿠키에 두는 이유: Railway App Sleeping 으로 로그인 도중 재시작돼도 살아남는다.
        MvcResult result = mockMvc.perform(get("/oauth2/authorization/kakao"))
                .andExpect(cookie().httpOnly(STATE_COOKIE, true))
                .andExpect(cookie().secure(STATE_COOKIE, true))
                .andReturn();

        String setCookie = stateSetCookieHeader(result);
        assertThat(setCookie).contains("SameSite=Lax").doesNotContain("SameSite=Strict");
        // 로그인 한 번 하는 동안만 살면 된다. 오래 두면 남의 state 를 재사용할 여지가 생긴다.
        assertThat(setCookie).containsPattern("Max-Age=([1-9]|[1-9][0-9]|[1-5][0-9]{2}|600);");
        // 콜백 주소에만 실린다.
        assertThat(setCookie).contains("Path=/login/oauth2/code/kakao");
        // 세션을 만들지 않는다 — 서버는 무상태다.
        assertThat(result.getRequest().getSession(false)).isNull();
    }

    @Test
    void authorization_forUnknownProvider_isNotFound_notServerError() throws Exception {
        // 카카오만 쓴다. 다른 id 로 시작점을 두드려도 500·스택트레이스가 아니라 404 다(QA 2026-12-04).
        mockMvc.perform(get("/oauth2/authorization/google")).andExpect(status().isNotFound());
    }

    @Test
    void springDefaultLogoutEndpoint_isOff() throws Exception {
        // 우리 로그아웃은 POST /api/auth/logout(쿠키 삭제). 라이브러리 기본 /logout 은 쿠키를 안 지워 혼란만 준다.
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/logout"))
                .andExpect(status().is4xxClientError());
    }

    // ─────────────────────────── 콜백 ───────────────────────────

    @Test
    void callback_withMatchingState_setsSessionAndGoesToCards() throws Exception {
        Started login = startLogin();
        given(kakaoTokenClient.getTokenResponse(any())).willReturn(kakaoToken("kakao-access-token"));
        given(authService.loginWithKakaoAccessToken("kakao-access-token"))
                .willReturn(AuthTokenResponse.bearer("access-jwt", "refresh-jwt", 3600L, "kakao_1"));

        mockMvc.perform(get("/login/oauth2/code/kakao")
                        .param("code", "auth-code")
                        .param("state", login.state)
                        .cookie(login.cookie))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "/cards"))
                .andExpect(cookie().value("bq_access", "access-jwt"))
                .andExpect(cookie().value("bq_refresh", "refresh-jwt"))
                // 쓰고 난 state 는 즉시 버린다 — 재사용 차단.
                .andExpect(cookie().maxAge(STATE_COOKIE, 0));

        // 토큰 교환에 쓴 code·redirect_uri 가 정확해야 카카오가 받아 준다.
        ArgumentCaptor<OAuth2AuthorizationCodeGrantRequest> grant =
                ArgumentCaptor.forClass(OAuth2AuthorizationCodeGrantRequest.class);
        then(kakaoTokenClient).should().getTokenResponse(grant.capture());
        assertThat(grant.getValue().getAuthorizationExchange().getAuthorizationResponse().getCode())
                .isEqualTo("auth-code");
        assertThat(grant.getValue().getAuthorizationExchange().getAuthorizationRequest().getRedirectUri())
                .isEqualTo(CALLBACK);
    }

    @Test
    void callback_withoutClientSecret_sendsThePkceVerifierMatchingTheChallenge() throws Exception {
        // Client Secret 을 안 켜면 라이브러리가 PKCE(code_challenge)를 붙인다. 그 짝인 code_verifier 를
        // 토큰 교환 때 보내지 못하면 카카오가 교환을 거절한다 — state 와 함께 쿠키에 보관해야 한다.
        MvcResult start = mockMvc.perform(get("/oauth2/authorization/kakao")).andReturn();
        Map<String, List<String>> query = UriComponentsBuilder
                .fromUri(URI.create(start.getResponse().getHeader(HttpHeaders.LOCATION))).build().getQueryParams();
        String challenge = decode(query.get("code_challenge").get(0));
        String state = decode(query.get("state").get(0));
        given(kakaoTokenClient.getTokenResponse(any())).willReturn(kakaoToken("kakao-access-token"));
        given(authService.loginWithKakaoAccessToken(anyString()))
                .willReturn(AuthTokenResponse.bearer("access-jwt", "refresh-jwt", 3600L, "kakao_1"));

        mockMvc.perform(get("/login/oauth2/code/kakao")
                        .param("code", "auth-code")
                        .param("state", state)
                        .cookie(start.getResponse().getCookie(STATE_COOKIE)))
                .andExpect(header().string(HttpHeaders.LOCATION, "/cards"));

        ArgumentCaptor<OAuth2AuthorizationCodeGrantRequest> grant =
                ArgumentCaptor.forClass(OAuth2AuthorizationCodeGrantRequest.class);
        then(kakaoTokenClient).should().getTokenResponse(grant.capture());
        String verifier = grant.getValue().getAuthorizationExchange().getAuthorizationRequest()
                .getAttribute(org.springframework.security.oauth2.core.endpoint.PkceParameterNames.CODE_VERIFIER);
        assertThat(verifier).isNotBlank();
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        assertThat(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest)).isEqualTo(challenge);
    }

    @Test
    void callback_withMismatchedState_isRejectedBeforeTouchingKakao() throws Exception {
        // 로그인 CSRF — 공격자가 자기 인가 코드를 피해자 브라우저에 밀어 넣어
        // 피해자를 공격자 계정으로 로그인시키는 공격. state 대조가 이걸 막는다.
        Started login = startLogin();

        mockMvc.perform(get("/login/oauth2/code/kakao")
                        .param("code", "attacker-code")
                        .param("state", "attacker-state-0123456789abcdef00")
                        .cookie(login.cookie))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "/?login_error=invalid_state"))
                .andExpect(cookie().doesNotExist("bq_access"));

        then(kakaoTokenClient).should(never()).getTokenResponse(any());
        then(authService).should(never()).loginWithKakaoAccessToken(anyString());
    }

    @Test
    void callback_withoutStateCookie_isRejected() throws Exception {
        mockMvc.perform(get("/login/oauth2/code/kakao")
                        .param("code", "auth-code")
                        .param("state", "some-state-0123456789abcdef000000"))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "/?login_error=invalid_state"));

        then(kakaoTokenClient).should(never()).getTokenResponse(any());
    }

    @Test
    void callback_withForgedStateCookie_isRejected() throws Exception {
        // 쿠키는 브라우저가 들고 오는 값이다 — 형식이 깨진 값이 와도 500 이 아니라 로그인 화면으로.
        mockMvc.perform(get("/login/oauth2/code/kakao")
                        .param("code", "auth-code")
                        .param("state", "x")
                        .cookie(new Cookie(STATE_COOKIE, "not-a-valid-value")))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "/?login_error=invalid_state"));

        then(kakaoTokenClient).should(never()).getTokenResponse(any());
    }

    @Test
    void callback_whenUserCancels_returnsToLoginQuietly() throws Exception {
        // 사용자가 카카오 동의 화면에서 "취소"를 누르면 code 대신 error 가 온다.
        Started login = startLogin();

        mockMvc.perform(get("/login/oauth2/code/kakao")
                        .param("error", "access_denied")
                        .param("state", login.state)
                        .cookie(login.cookie))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "/?login_error=cancelled"));

        then(kakaoTokenClient).should(never()).getTokenResponse(any());
    }

    @Test
    void callback_whenCodeExchangeFails_returnsToLoginWithError() throws Exception {
        // 만료·재사용된 code, 등록 안 된 redirect_uri 등.
        Started login = startLogin();
        given(kakaoTokenClient.getTokenResponse(any()))
                .willThrow(new OAuth2AuthorizationException(new OAuth2Error("invalid_grant")));

        mockMvc.perform(get("/login/oauth2/code/kakao")
                        .param("code", "expired-code")
                        .param("state", login.state)
                        .cookie(login.cookie))
                .andExpect(status().isFound())
                // 브라우저가 이동해 온 요청이라 JSON 에러가 아니라 로그인 화면으로 돌려보낸다.
                .andExpect(header().string(HttpHeaders.LOCATION, "/?login_error=failed"))
                .andExpect(cookie().doesNotExist("bq_access"));
    }

    @Test
    void callback_whenOurLoginRejectsTheToken_returnsToLoginWithError() throws Exception {
        // 다른 카카오 앱의 토큰(앱 ID 불일치) 등 — 앱 로그인과 같은 검증을 거친다.
        Started login = startLogin();
        given(kakaoTokenClient.getTokenResponse(any())).willReturn(kakaoToken("kakao-access-token"));
        given(authService.loginWithKakaoAccessToken(anyString()))
                .willThrow(new UnauthorizedException("Invalid kakao token."));

        mockMvc.perform(get("/login/oauth2/code/kakao")
                        .param("code", "auth-code")
                        .param("state", login.state)
                        .cookie(login.cookie))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "/?login_error=failed"))
                .andExpect(cookie().doesNotExist("bq_access"));
    }

    // ─────────────────────────── helpers ───────────────────────────

    private static final class Started {
        private final String state;
        private final Cookie cookie;

        private Started(String state, Cookie cookie) {
            this.state = state;
            this.cookie = cookie;
        }
    }

    /** 실제 흐름대로 시작점을 거쳐 state 와 그 쿠키를 얻는다. */
    private Started startLogin() throws Exception {
        MvcResult result = mockMvc.perform(get("/oauth2/authorization/kakao")).andReturn();
        URI location = URI.create(result.getResponse().getHeader(HttpHeaders.LOCATION));
        String state = decode(UriComponentsBuilder.fromUri(location).build().getQueryParams().get("state").get(0));
        return new Started(state, result.getResponse().getCookie(STATE_COOKIE));
    }

    private OAuth2AccessTokenResponse kakaoToken(String value) {
        return OAuth2AccessTokenResponse.withToken(value)
                .tokenType(OAuth2AccessToken.TokenType.BEARER)
                .expiresIn(3600)
                .build();
    }

    private String stateSetCookieHeader(MvcResult result) {
        return result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(value -> value.startsWith(STATE_COOKIE + "="))
                .findFirst()
                .orElseThrow();
    }

    private String decode(String value) {
        return java.net.URLDecoder.decode(value, java.nio.charset.StandardCharsets.UTF_8);
    }
}
