package com.businesscard.integration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.businesscard.auth.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 카카오 REST API 키가 없을 때(로컬 기본값·키를 아직 안 넣은 운영).
 * 서버는 정상으로 떠야 하고, 로그인 버튼은 첫 화면에 "아직 설정 안 됨" 안내로 돌려보낸다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "file.upload-dir=build/test-uploads-kakao-off",
        "app.jwt.secret=test-jwt-secret-key-at-least-32-characters-long",
        "app.kakao.rest-api-key="
})
class KakaoWebLoginNotConfiguredIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private AuthService authService;

    @Test
    void loginButton_withoutKey_explainsInsteadOfFailing() throws Exception {
        mockMvc.perform(get("/api/auth/kakao/authorize"))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "/?login_error=not_configured"));
    }

    @Test
    void libraryEntryPoint_withoutKey_doesNotCrash() throws Exception {
        // 주소를 직접 쳐서 들어와도 500 이 아니라 같은 안내로.
        mockMvc.perform(get("/oauth2/authorization/kakao"))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "/?login_error=not_configured"));
    }
}
