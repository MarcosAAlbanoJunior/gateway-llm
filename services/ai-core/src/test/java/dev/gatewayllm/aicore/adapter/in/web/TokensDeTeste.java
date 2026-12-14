package dev.gatewayllm.aicore.adapter.in.web;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/** Emite JWTs assinados com uma chave RSA gerada no teste, no formato dos tokens do Keycloak. */
public final class TokensDeTeste {

    public static final String EMISSOR = "http://keycloak.teste/realms/gateway-llm";
    public static final String AUDIENCIA = "ai-core";

    private final KeyPair chaves;

    public TokensDeTeste() {
        this.chaves = gerarChaves();
    }

    private static KeyPair gerarChaves() {
        try {
            var gerador = KeyPairGenerator.getInstance("RSA");
            gerador.initialize(2048);
            return gerador.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public RSAPublicKey chavePublica() {
        return (RSAPublicKey) chaves.getPublic();
    }

    /** Token válido de um usuário com os realm roles dados. */
    public String comPapeis(String... papeis) {
        return emitir(c -> c.claim("realm_access", Map.of("roles", List.of(papeis))));
    }

    /** Token válido, com ajustes nas claims (ex.: tirar o {@code aud}, vencer o {@code exp}). */
    public String emitir(UnaryOperator<JWTClaimsSet.Builder> ajuste) {
        Instant agora = Instant.now();
        var claims = new JWTClaimsSet.Builder()
                .issuer(EMISSOR)
                .subject("sub-de-teste")
                .audience(List.of(AUDIENCIA, "account"))
                .issueTime(Date.from(agora))
                .expirationTime(Date.from(agora.plusSeconds(300)))
                .claim("realm_access", Map.of("roles", List.of("analista")));
        return assinar(ajuste.apply(claims).build(), chaves);
    }

    static String assinar(JWTClaimsSet claims, KeyPair chaves) {
        try {
            var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
            jwt.sign(new RSASSASigner(chaves.getPrivate()));
            return jwt.serialize();
        } catch (com.nimbusds.jose.JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
