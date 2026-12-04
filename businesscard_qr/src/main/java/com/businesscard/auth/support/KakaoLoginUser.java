package com.businesscard.auth.support;

import com.businesscard.auth.dto.AuthTokenResponse;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.user.OAuth2User;

/**
 * 웹 카카오 로그인에 성공한 사용자 — 우리가 발급한 세션 토큰을 성공 처리기({@link KakaoLoginHandlers})까지 나른다.
 * 서버 세션에 저장되지 않는다(무상태).
 */
@Getter
public class KakaoLoginUser implements OAuth2User {

    private final AuthTokenResponse tokens;

    public KakaoLoginUser(AuthTokenResponse tokens) {
        this.tokens = tokens;
    }

    @Override
    public Map<String, Object> getAttributes() {
        return Map.of("id", tokens.getUserId());
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return Collections.emptyList();
    }

    @Override
    public String getName() {
        return tokens.getUserId();
    }
}
