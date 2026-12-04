package com.businesscard.auth.service;

import com.businesscard.common.exception.BusinessRuleException;
import com.businesscard.common.exception.UnauthorizedException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

/**
 * 카카오 API 와 이야기하는 부분 — 호출·응답 해석·토큰 출처 검증.
 *
 * <p>{@link AuthService} 는 "누구인지 확인하고 우리 토큰을 발급한다" 는 흐름만 맡고,
 * 외부 시스템의 사정(HTTP·JSON 모양·필드 길이)은 여기서 흡수한다.
 */
@Component
@RequiredArgsConstructor
public class KakaoApiClient {

    /** UserEntity 의 email / nickname 컬럼 길이와 같은 값이다. */
    private static final int MAX_EMAIL_LENGTH = 100;
    private static final int MAX_NICKNAME_LENGTH = 100;

    private final ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Value("${app.kakao.user-info-uri:https://kapi.kakao.com/v2/user/me}")
    private String userInfoUri;

    @Value("${app.kakao.token-info-uri:https://kapi.kakao.com/v1/user/access_token_info}")
    private String tokenInfoUri;

    @Value("${app.kakao.expected-app-id:}")
    private String expectedAppId;

    /**
     * 이 액세스 토큰이 <b>우리 앱에서 발급된 것</b>인지 확인한다.
     *
     * <p>이걸 건너뛰면 다른 카카오 앱이 발급한 토큰으로도 로그인이 통과한다.
     * 카카오 회원번호는 앱마다 따로 부여되므로 id 공간이 겹치면 <b>남의 계정으로 로그인</b>될 수 있다
     * (access token audience confusion). 그래서 운영에서는 {@code APP_KAKAO_EXPECTED_APP_ID} 가
     * 없으면 {@code RailwayDeploymentValidator} 가 아예 부팅을 막는다.
     */
    public void verifyTokenAudience(String kakaoAccessToken) {
        if (expectedAppId == null || expectedAppId.isBlank()) {
            return;
        }
        requireToken(kakaoAccessToken);

        JsonNode root = getJson(tokenInfoUri, kakaoAccessToken);
        JsonNode appId = root.get("app_id");
        if (appId == null || appId.isNull() || !expectedAppId.trim().equals(appId.asText())) {
            throw new UnauthorizedException("Invalid kakao token.");
        }
    }

    public KakaoUserProfile fetchUserProfile(String kakaoAccessToken) {
        requireToken(kakaoAccessToken);

        JsonNode root = getJson(userInfoUri, kakaoAccessToken);
        JsonNode idNode = root.get("id");
        if (idNode == null || idNode.isNull()) {
            throw new UnauthorizedException("Invalid kakao profile.");
        }

        JsonNode account = root.path("kakao_account");
        // 카카오가 주는 값은 우리가 통제하지 못한다. 컬럼 길이를 넘으면 저장이 터져
        // **로그인 자체가 500 으로 실패**하므로, 들어오는 경계에서 잘라 둔다.
        return new KakaoUserProfile(
                idNode.asText(),
                truncate(textOrNull(account.path("email")), MAX_EMAIL_LENGTH),
                truncate(textOrNull(account.path("profile").path("nickname")), MAX_NICKNAME_LENGTH));
    }

    private JsonNode getJson(String uri, String kakaoAccessToken) {
        HttpResponse<String> response = send(uri, kakaoAccessToken);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new UnauthorizedException("Invalid kakao token.");
        }
        try {
            return objectMapper.readTree(response.body());
        } catch (IOException e) {
            throw new UnauthorizedException("Failed to parse kakao response.");
        }
    }

    private HttpResponse<String> send(String uri, String kakaoAccessToken) {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(uri))
                // 카카오가 응답하지 않을 때 요청 스레드가 무한히 잡히지 않도록 상한을 둔다.
                .timeout(Duration.ofSeconds(10))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + kakaoAccessToken)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .GET()
                .build();
        return sendRequest(request);
    }

    /** 실제 전송. 네트워크 실패는 "카카오 확인 불가"로 통일한다 — 인증을 통과시키지 않는 쪽으로. */
    private HttpResponse<String> sendRequest(HttpRequest request) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UnauthorizedException("Failed to reach kakao.");
        } catch (IOException e) {
            throw new UnauthorizedException("Failed to reach kakao.");
        }
    }

    private void requireToken(String kakaoAccessToken) {
        if (kakaoAccessToken == null || kakaoAccessToken.isBlank()) {
            throw new BusinessRuleException("kakao access token is required.");
        }
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private String textOrNull(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String text = node.asText();
        return text == null || text.isBlank() ? null : text;
    }
}
