package com.cloudcockpit.gateway;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Kiểm tra JWT agent do server cấp ở POST /api/v1/agent/session (AgentSessionService):
 * HS256, iss=cloud-cockpit-agent, typ=agent, sub=UUID provider, còn hạn.
 * Không tra DB: provider bị khóa vẫn qua được tới khi JWT hết hạn (tối đa session-ttl),
 * nhưng server vẫn chặn từng request vì kiểm tra trạng thái provider theo UUID.
 */
@Component
public class AgentJwtVerifier {

    public static final String ISSUER = "cloud-cockpit-agent";
    public static final String TYPE = "agent";

    /** Danh tính agent sau khi kiểm tra JWT. */
    public record AgentIdentity(UUID providerId, Instant expiresAt) {}

    public static class InvalidTokenException extends Exception {
        public InvalidTokenException(String message) {
            super(message);
        }
    }

    private final MACVerifier verifier;
    private final GatewayProperties properties;
    private final Clock clock;

    @Autowired
    public AgentJwtVerifier(GatewayProperties properties) {
        this(properties, Clock.systemUTC());
    }

    AgentJwtVerifier(GatewayProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        byte[] key = Base64.getDecoder().decode(properties.sessionKey());
        if (key.length < 32) {
            throw new IllegalStateException("gateway.session-key phải dài tối thiểu 32 byte");
        }
        try {
            this.verifier = new MACVerifier(key);
        } catch (JOSEException e) {
            throw new IllegalStateException("gateway.session-key không hợp lệ", e);
        }
    }

    /** Lấy token từ header "Authorization: Bearer xxx" rồi kiểm tra. */
    public AgentIdentity verifyHeader(String authorization) throws InvalidTokenException {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw new InvalidTokenException("Missing bearer token");
        }
        String token = authorization.substring(7).trim();
        if (token.isEmpty() || token.length() > 4096) {
            throw new InvalidTokenException("Missing bearer token");
        }
        return verify(token);
    }

    public AgentIdentity verify(String token) throws InvalidTokenException {
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm()) || !jwt.verify(verifier)) {
                throw new InvalidTokenException("Invalid token signature");
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            if (!ISSUER.equals(claims.getIssuer()) || !TYPE.equals(claims.getStringClaim("typ"))) {
                throw new InvalidTokenException("Wrong token type");
            }
            Date expiration = claims.getExpirationTime();
            Instant now = clock.instant();
            if (expiration == null || expiration.toInstant().plus(properties.clockSkew()).isBefore(now)) {
                throw new InvalidTokenException("Token expired");
            }
            return new AgentIdentity(UUID.fromString(claims.getSubject()), expiration.toInstant());
        } catch (ParseException | JOSEException | IllegalArgumentException | NullPointerException e) {
            throw new InvalidTokenException("Invalid token");
        }
    }
}
