package com.mockdashboard.backend.config;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;

import javax.sql.DataSource;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.util.StringUtils;

@Configuration
@Profile("postgres")
@EnableConfigurationProperties(PostgresJdbcProperties.class)
public class PostgresJdbcConfig {

    private static final Set<String> ACCEPTED_SSL_MODES = Set.of("require", "verify-ca", "verify-full");

    @Bean
    DataSource postgresDataSource(PostgresJdbcProperties properties) {
        if (!StringUtils.hasText(properties.getUrl())) {
            throw new IllegalStateException("Missing PostgreSQL URL. Set DATABASE_URL.");
        }

        PostgresConnectionDetails connectionDetails;
        try {
            connectionDetails = parseConnectionString(properties.getUrl());
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                "Invalid PostgreSQL URL. Set DATABASE_URL to a valid PostgreSQL connection string.",
                exception
            );
        }

        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.postgresql.Driver");
        dataSource.setUrl(connectionDetails.jdbcUrl());
        dataSource.setUsername(connectionDetails.username());
        dataSource.setPassword(connectionDetails.password());
        return dataSource;
    }

    @Bean
    JdbcTemplate jdbcTemplate(DataSource postgresDataSource) {
        return new JdbcTemplate(postgresDataSource);
    }

    static PostgresConnectionDetails parseConnectionString(String connectionString) {
        try {
            URI uri = new URI(connectionString.trim());
            String scheme = uri.getScheme();
            if (!("postgresql".equalsIgnoreCase(scheme) || "postgres".equalsIgnoreCase(scheme))
                || !StringUtils.hasText(uri.getRawAuthority())
                || !StringUtils.hasText(uri.getRawPath())
                || uri.getRawFragment() != null) {
                throw new IllegalArgumentException("Expected a PostgreSQL connection URI with a database.");
            }
            requireSslMode(uri.getRawQuery());

            String authority = uri.getRawAuthority();
            String userInfo = uri.getRawUserInfo();
            int credentialsSeparator = authority.lastIndexOf('@');
            if (!StringUtils.hasText(userInfo) || credentialsSeparator < 0) {
                throw new IllegalArgumentException("The PostgreSQL connection URI must include username and password.");
            }

            int passwordSeparator = userInfo.indexOf(':');
            if (passwordSeparator < 1 || passwordSeparator == userInfo.length() - 1) {
                throw new IllegalArgumentException("The PostgreSQL connection URI must include username and password.");
            }

            String username = decodeUriComponent(userInfo.substring(0, passwordSeparator));
            String password = decodeUriComponent(userInfo.substring(passwordSeparator + 1));
            String jdbcUrl = "jdbc:postgresql://"
                + authority.substring(credentialsSeparator + 1)
                + uri.getRawPath();
            if (uri.getRawQuery() != null) {
                String query = uri.getRawQuery()
                .replaceAll(
                    "(^|&)channel_binding=",
                    "$1channelBinding=");

                jdbcUrl += "?" + query;
            }

            return new PostgresConnectionDetails(jdbcUrl, username, password);
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException("Malformed PostgreSQL connection URI.", exception);
        }
    }

    private static void requireSslMode(String rawQuery) {
        ArrayList<String> sslModes = new ArrayList<>();
        if (rawQuery != null) {
            for (String parameter : rawQuery.split("&")) {
                int separator = parameter.indexOf('=');
                String name = separator < 0 ? parameter : parameter.substring(0, separator);
                if ("sslmode".equalsIgnoreCase(decodeUriComponent(name))) {
                    String value = separator < 0 ? "" : parameter.substring(separator + 1);
                    sslModes.add(decodeUriComponent(value).toLowerCase(Locale.ROOT));
                }
            }
        }
        if (sslModes.size() != 1 || !ACCEPTED_SSL_MODES.contains(sslModes.get(0))) {
            throw new IllegalArgumentException(
                "The PostgreSQL connection URI must specify sslmode=require, verify-ca, or verify-full."
            );
        }
    }

    private static String decodeUriComponent(String value) {
        return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
    }
}

record PostgresConnectionDetails(String jdbcUrl, String username, String password) {
}
