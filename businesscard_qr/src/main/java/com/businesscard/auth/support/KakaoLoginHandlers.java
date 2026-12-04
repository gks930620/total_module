package com.businesscard.auth.support;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

/**
 * 웹 카카오 로그인의 끝 — 성공하면 세션 쿠키를 심고 목록으로, 실패하면 첫 화면으로 사유를 들고 간다.
 *
 * <p>모든 응답이 302 다. 사용자가 주소창으로 이동해 온 요청이라 JSON 에러를 주면 화면에 날 JSON 이 뜬다.
 * 사유는 정해진 단어로만 넘긴다(웹앱 LoginPage 의 LOGIN_ERRORS) — 라이브러리의 오류 문장을 주소에 싣지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KakaoLoginHandlers implements AuthenticationSuccessHandler, AuthenticationFailureHandler {

    /** 로그인 후 갈 곳. 쿼리로 받지 않는다 — 받으면 열린 리다이렉트(open redirect)가 된다. */
    private static final String AFTER_LOGIN = "/cards";

    /** state 가 없거나 다르다 — 로그인 CSRF 시도이거나, 쿠키가 만료된(10분) 로그인. */
    private static final Set<String> INVALID_STATE = Set.of("authorization_request_not_found", "invalid_state_parameter");

    private final AuthCookies authCookies;

    @Override
    public void onAuthenticationSuccess(
            HttpServletRequest request, HttpServletResponse response, Authentication authentication
    ) throws IOException {
        if (!(authentication.getPrincipal() instanceof KakaoLoginUser user)) {
            toLogin(response, "failed");
            return;
        }
        authCookies.writeSession(response, user.getTokens());
        response.sendRedirect(AFTER_LOGIN);
    }

    @Override
    public void onAuthenticationFailure(
            HttpServletRequest request, HttpServletResponse response, AuthenticationException exception
    ) throws IOException {
        String code = exception instanceof OAuth2AuthenticationException oauth
                ? oauth.getError().getErrorCode()
                : "unknown";
        String reason;
        if ("access_denied".equals(code)) {
            reason = "cancelled"; // 동의 화면에서 "취소" — 오류가 아니라 의사 표시다
        } else if (INVALID_STATE.contains(code)) {
            reason = "invalid_state";
        } else {
            reason = "failed";
            log.warn("웹 카카오 로그인 실패: {}", code);
        }
        toLogin(response, reason);
    }

    /** state 쿠키는 라이브러리가 콜백에서 꺼낼 때(CookieOAuth2AuthorizationRequestRepository.remove) 이미 지웠다. */
    private void toLogin(HttpServletResponse response, String reason) throws IOException {
        response.sendRedirect("/?login_error=" + reason);
    }
}
