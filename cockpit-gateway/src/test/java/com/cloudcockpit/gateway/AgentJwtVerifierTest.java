package com.cloudcockpit.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AgentJwtVerifierTest {

    private static final byte[] KEY = "0123456789abcdef0123456789abcdef-test-key".getBytes();
    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");

    private final GatewayProperties properties = new GatewayProperties("secret",
            Base64.getEncoder().encodeToString(KEY), null, 1, null, Duration.ofSeconds(30));
    private final AgentJwtVerifier verifier = new AgentJwtVerifier(properties, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void acceptsValidAgentToken() throws Exception {
        UUID provider = UUID.randomUUID();
        String token = sign(KEY, "cloud-cockpit-agent", "agent", provider.toString(), NOW.plusSeconds(900));

        AgentJwtVerifier.AgentIdentity identity = verifier.verifyHeader("Bearer " + token);

        assertThat(identity.providerId()).isEqualTo(provider);
        assertThat(identity.expiresAt()).isEqualTo(NOW.plusSeconds(900));
    }

    @Test
    void rejectsExpiredToken() throws Exception {
        String token = sign(KEY, "cloud-cockpit-agent", "agent", UUID.randomUUID().toString(), NOW.minusSeconds(60));
        assertThatThrownBy(() -> verifier.verify(token)).isInstanceOf(AgentJwtVerifier.InvalidTokenException.class);
    }

    @Test
    void acceptsTokenWithinClockSkew() throws Exception {
        String token = sign(KEY, "cloud-cockpit-agent", "agent", UUID.randomUUID().toString(), NOW.minusSeconds(10));
        assertThat(verifier.verify(token)).isNotNull();
    }

    @Test
    void rejectsUserAccessToken() throws Exception {
        // JWT của người dùng web (typ=access, iss=cloud-cockpit) không được dùng làm token agent
        String token = sign(KEY, "cloud-cockpit", "access", "admin", NOW.plusSeconds(900));
        assertThatThrownBy(() -> verifier.verify(token)).isInstanceOf(AgentJwtVerifier.InvalidTokenException.class);
    }

    @Test
    void rejectsWrongSignature() throws Exception {
        byte[] other = "another-key-another-key-another-key-123".getBytes();
        String token = sign(other, "cloud-cockpit-agent", "agent", UUID.randomUUID().toString(), NOW.plusSeconds(900));
        assertThatThrownBy(() -> verifier.verify(token)).isInstanceOf(AgentJwtVerifier.InvalidTokenException.class);
    }

    @Test
    void rejectsLongLivedAccessTokenAndGarbage() {
        assertThatThrownBy(() -> verifier.verifyHeader("Bearer 3q2-7wAbCdEfGhIjKlMnOpQrStUvWxYz0123456789a"))
                .isInstanceOf(AgentJwtVerifier.InvalidTokenException.class);
        assertThatThrownBy(() -> verifier.verifyHeader(null)).isInstanceOf(AgentJwtVerifier.InvalidTokenException.class);
        assertThatThrownBy(() -> verifier.verifyHeader("Basic abc")).isInstanceOf(AgentJwtVerifier.InvalidTokenException.class);
    }

    private static String sign(byte[] key, String issuer, String type, String subject, Instant expiresAt) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(subject)
                .claim("typ", type)
                .issueTime(Date.from(NOW))
                .expirationTime(Date.from(expiresAt))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        jwt.sign(new MACSigner(key));
        return jwt.serialize();
    }
}
