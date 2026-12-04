package com.businesscard.auth.support;

import com.businesscard.auth.config.KakaoWebLoginConfig;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;
import org.springframework.stereotype.Component;

/**
 * 카카오 로그인 왕복 동안의 state 를 <b>서버 메모리(세션)가 아니라 쿠키</b>에 둔다.
 *
 * <p>라이브러리 기본값(HttpSession)은 Railway App Sleeping 으로 로그인 도중 서버가 재시작되면 state 가
 * 사라져 로그인이 실패한다. 우리 서버는 세션을 쓰지 않는다(무상태).
 *
 * <p><b>쿠키에는 문자열만 담는다</b> — {@code state.base64url(redirectUri).codeVerifier}.
 * code_verifier 는 Client Secret 이 없을 때 라이브러리가 붙이는 PKCE 의 짝이다(없으면 빈칸) —
 * 빠뜨리면 토큰 교환이 거절된다. 요청 객체를 직렬화해 쿠키에 넣는
 * 흔한 예제는 쓰지 않는다: 쿠키는 브라우저가 들고 오는 값이라, 그걸 역직렬화하면 그대로 공격 통로가 된다.
 * 나머지(client_id·인가 주소 등)는 서버 설정에서 다시 만든다.
 *
 * <p>쿠키 속성은 {@link AuthCookies#oauthState} — {@code SameSite=Lax}(교차 사이트 콜백에 실려야 한다).
 */
@Component
@RequiredArgsConstructor
public class CookieOAuth2AuthorizationRequestRepository
        implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

    private static final String SEPARATOR = ".";

    private final AuthCookies authCookies;
    private final ClientRegistrationRepository clientRegistrationRepository;

    @Override
    public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
        String stateParam = request.getParameter(OAuth2ParameterNames.STATE);
        if (stateParam == null) {
            return null;
        }
        return authCookies.readOauthState(request)
                .flatMap(this::parse)
                // 콜백의 state 가 쿠키의 것과 같아야 한다 — 로그인 CSRF 차단(시간 일정 비교).
                .filter(stored -> MessageDigest.isEqual(
                        stored.state.getBytes(StandardCharsets.UTF_8),
                        stateParam.getBytes(StandardCharsets.UTF_8)))
                .map(this::rebuild)
                .orElse(null);
    }

    @Override
    public void saveAuthorizationRequest(
            OAuth2AuthorizationRequest authorizationRequest,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        if (authorizationRequest == null) {
            clear(response);
            return;
        }
        String redirectUri = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(authorizationRequest.getRedirectUri().getBytes(StandardCharsets.UTF_8));
        String verifier = authorizationRequest.getAttribute(PkceParameterNames.CODE_VERIFIER);
        authCookies.write(response, authCookies.oauthState(
                authorizationRequest.getState() + SEPARATOR + redirectUri + SEPARATOR + (verifier == null ? "" : verifier)));
    }

    /** 성공이든 실패든 한 번 꺼내면 버린다 — 재사용 차단. */
    @Override
    public OAuth2AuthorizationRequest removeAuthorizationRequest(
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        OAuth2AuthorizationRequest loaded = loadAuthorizationRequest(request);
        clear(response);
        return loaded;
    }

    private void clear(HttpServletResponse response) {
        authCookies.write(response, authCookies.clearedOauthState());
    }

    /** state·redirectUri·verifier 는 모두 base64url 이라 "." 이 들어가지 않는다 — 정확히 세 칸이어야 한다. */
    private Optional<Stored> parse(String cookieValue) {
        String[] parts = cookieValue.split(Pattern.quote(SEPARATOR), -1);
        if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty()) {
            return Optional.empty();
        }
        try {
            String redirectUri = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            return Optional.of(new Stored(parts[0], redirectUri, parts[2].isEmpty() ? null : parts[2]));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private OAuth2AuthorizationRequest rebuild(Stored stored) {
        ClientRegistration registration =
                clientRegistrationRepository.findByRegistrationId(KakaoWebLoginConfig.REGISTRATION_ID);
        if (registration == null) {
            return null;
        }
        return OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri(registration.getProviderDetails().getAuthorizationUri())
                .clientId(registration.getClientId())
                .redirectUri(stored.redirectUri)
                .scopes(registration.getScopes())
                .state(stored.state)
                .attributes(attributes -> {
                    attributes.put(OAuth2ParameterNames.REGISTRATION_ID, registration.getRegistrationId());
                    if (stored.codeVerifier != null) {
                        attributes.put(PkceParameterNames.CODE_VERIFIER, stored.codeVerifier);
                    }
                })
                .build();
    }

    private static final class Stored {
        private final String state;
        private final String redirectUri;
        private final String codeVerifier;

        private Stored(String state, String redirectUri, String codeVerifier) {
            this.state = state;
            this.redirectUri = redirectUri;
            this.codeVerifier = codeVerifier;
        }
    }
}
