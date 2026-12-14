package dev.gatewayllm.aicore.config;

import dev.gatewayllm.aicore.adapter.in.web.ValidadorDeJwt;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmModeloDeChat;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmPropriedades;
import dev.gatewayllm.aicore.application.Conversar;
import dev.gatewayllm.aicore.application.ModeloDeChat;
import jakarta.servlet.DispatcherType;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

/** Liga os adapters ao núcleo. O núcleo não conhece Spring; só esta classe monta as peças. */
@Configuration
@EnableConfigurationProperties({LiteLlmPropriedades.class, SegurancaPropriedades.class})
class AiCoreConfig {

    @Bean
    ModeloDeChat modeloDeChat(LiteLlmPropriedades props) {
        return LiteLlmModeloDeChat.criar(props);
    }

    @Bean
    Conversar conversar(ModeloDeChat modelo) {
        return new Conversar(modelo);
    }

    @Bean
    JwtDecoder jwtDecoder(SegurancaPropriedades props) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(props.jwkSetUri()).build();
        decoder.setJwtValidator(ValidadorDeJwt.para(props.emissor(), props.audiencia()));
        return decoder;
    }

    @Bean
    SecurityFilterChain seguranca(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(a -> a
                        // O SSE termina num dispatch assíncrono da mesma requisição, já autenticada.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/actuator/health/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults()))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }
}
