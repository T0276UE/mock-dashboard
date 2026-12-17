package com.mockdashboard.backend.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

import jakarta.servlet.DispatcherType;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final Profiles LOCAL = Profiles.of("local & !postgres & !production");
    private static final Profiles DEVELOPMENT_AUTH = Profiles.of(
        "postgres & development-auth & !production"
    );
    private static final Profiles POSTGRES = Profiles.of("postgres & !production");

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, Environment environment) throws Exception {
        boolean localProfile = environment.acceptsProfiles(LOCAL);
        boolean developmentAuthProfile = environment.acceptsProfiles(DEVELOPMENT_AUTH);
        boolean postgresProfile = environment.acceptsProfiles(POSTGRES);

        CookieCsrfTokenRepository csrfTokenRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfTokenRepository.setCookieCustomizer(cookie -> cookie
            .path("/")
            .sameSite("Lax")
            .secure(!localProfile && !developmentAuthProfile));

        if (!"none".equalsIgnoreCase(environment.getProperty("spring.main.web-application-type"))) {
            http.cors(Customizer.withDefaults());
        }
        http
            .csrf(csrf -> csrf
                .csrfTokenRepository(csrfTokenRepository)
                .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
            .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
            .authorizeHttpRequests(auth -> {
                auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();
                auth.requestMatchers(
                    "/actuator/**",
                    "/v3/api-docs/**",
                    "/swagger-ui/**",
                    "/swagger-ui.html",
                    "/api/v1/security/csrf"
                ).permitAll();

                if (localProfile) {
                    auth.requestMatchers("/api/v1/auth/**", "/api/v1/dev/**").permitAll()
                        .anyRequest().authenticated();
                } else if (developmentAuthProfile) {
                    auth.requestMatchers("/api/v1/dev/users", "/api/v1/dev/session").permitAll()
                        .requestMatchers("/api/v1/me/context", "/api/v1/session/me").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/users").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/management-tree").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/users/*/customers").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/users/*/customers").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/users/*/role").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/users/*/manager").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/local-vin-access").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/local-vin-access").authenticated()
                        .requestMatchers(
                            "/api/v1/users/*/**",
                            "/api/v1/users/authorization/**",
                            "/api/v1/local-vin-access/**",
                            "/api/v1/customer-access/**"
                        ).denyAll()
                        .anyRequest().denyAll();
                } else if (postgresProfile) {
                    auth.requestMatchers("/api/v1/session/me").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/users").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/users/*/customers").authenticated()
                        .requestMatchers(
                            "/api/v1/dev/**",
                            "/api/v1/me/context",
                            "/api/v1/users/*/**",
                            "/api/v1/users/authorization/**",
                            "/api/v1/local-vin-access/**",
                            "/api/v1/customer-access/**"
                        ).denyAll()
                        .anyRequest().denyAll();
                } else {
                    auth.anyRequest().denyAll();
                }
            })
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
            .httpBasic(httpBasic -> httpBasic.disable())
            .formLogin(form -> form.disable())
            .logout(logout -> logout.disable())
            .anonymous(Customizer.withDefaults());

        return http.build();
    }
}
