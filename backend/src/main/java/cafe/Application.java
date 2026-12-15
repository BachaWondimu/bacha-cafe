package cafe;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

@SpringBootApplication
@EnableScheduling
public class Application {
  public static void main(String[] args) {
    SpringApplication.run(Application.class, args);
  }

  @Bean
  SecretKeySpec key(@Value("${JWT_SECRET}") String secret) {
    if (secret.length() < 32) throw new IllegalArgumentException("JWT_SECRET needs 32 characters");
    return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
  }

  @Bean
  JwtDecoder decoder(SecretKeySpec key) {
    var decoder = NimbusJwtDecoder.withSecretKey(key).build();
    decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer("bacha-cafe"));
    return decoder;
  }

  @Bean
  SecurityFilterChain security(HttpSecurity http) throws Exception {
    return http.csrf(c -> c.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(
            a ->
                a.requestMatchers(
                        "/actuator/**",
                        "/api/v1/auth/login",
                        "/api/v1/auth/register",
                        "/api/v1/auth/refresh",
                        "/api/v1/auth/logout",
                        "/api/v1/payments/webhook")
                    .permitAll()
                    .requestMatchers(
                        org.springframework.http.HttpMethod.GET,
                        "/api/v1/products/**",
                        "/api/v1/inventory/**")
                    .permitAll()
                    .anyRequest()
                    .authenticated())
        .oauth2ResourceServer(o -> o.jwt(j -> {}))
        .build();
  }

  @Bean
  RestClient catalog(
      RestClient.Builder builder, @Value("${CATALOG_URL:http://localhost:8082}") String url) {
    var f = new SimpleClientHttpRequestFactory();
    f.setReadTimeout(3000);
    f.setConnectTimeout(2000);
    return builder.baseUrl(url).requestFactory(f).build();
  }

  static void check(boolean condition, int code, String why) {
    if (!condition) throw new ResponseStatusException(HttpStatus.valueOf(code), why);
  }

  static UUID uid(Jwt jwt) {
    return UUID.fromString(jwt.getSubject());
  }

  static boolean staff(Jwt jwt) {
    return Set.of("STAFF", "ADMIN").contains(jwt.getClaimAsString("role"));
  }
}

@RestControllerAdvice
class Errors {
  @ExceptionHandler(DuplicateKeyException.class)
  ProblemDetail duplicate() {
    return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Already exists");
  }

  @ExceptionHandler(org.springframework.web.client.RestClientException.class)
  ProblemDetail unavailable() {
    return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Catalog unavailable");
  }
}
