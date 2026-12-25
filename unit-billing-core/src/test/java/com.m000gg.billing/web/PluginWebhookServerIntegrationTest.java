/*
 * Copyright 2026 Vladyslav Livandovskyi
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.m000gg.billing.web;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs against a real embedded servlet container (Tomcat) rather than MockMvc so that
 * servlet parameter parsing and InputStream consumption behave identically to production.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class PluginWebhookServerIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    private static Path pluginTempRoot;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws IOException {
        if (pluginTempRoot == null) {
            pluginTempRoot = PluginWebhookIntegrationTest.buildMockWebhookPluginRoot();
        }
        Path pluginDir = pluginTempRoot.resolve("plugins");
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("unitbilling.configuration.plugins.directory", pluginDir::toString);
    }

    @AfterAll
    static void cleanPluginDirectory() throws IOException {
        PluginWebhookIntegrationTest.deleteDirectoryRecursively(pluginTempRoot);
    }

    @LocalServerPort
    private int port;

    private final HttpClient httpClient = HttpClient.newHttpClient();

    @Test
    void formUrlEncodedPost_PreservesRawBodyAndParametersInEmbeddedTomcat() throws Exception {
        String formBody = "data=payload123&signature=sig456&tag=f";

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/webhooks/plugins/mock-webhook/callback?tag=q&lang=ru"))
                .header("Content-Type", MediaType.APPLICATION_FORM_URLENCODED_VALUE)
                .header("X-Signature", "hdr-789")
                .POST(HttpRequest.BodyPublishers.ofString(formBody, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("path=/callback")
                .contains("data=payload123")
                .contains("sig=sig456")
                .contains("tag=[q, f]")
                .contains("hdr=hdr-789")
                .contains("raw=" + formBody);
        assertThat(response.headers().allValues("Set-Cookie"))
                .noneMatch(cookie -> cookie.contains("JSESSIONID"));
    }

    @Test
    void oversizedFormUrlEncodedPost_Returns413InEmbeddedTomcat() throws Exception {
        // Larger than PluginWebhookController's 1 MiB limit, but under Tomcat's default 2 MiB maxPostSize,
        // so pre-consumption by parameter parsing would silently mask the 413 check.
        String oversizedForm = "data=" + "a".repeat(1024 * 1024);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/webhooks/plugins/mock-webhook/callback"))
                .header("Content-Type", MediaType.APPLICATION_FORM_URLENCODED_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(oversizedForm, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        assertThat(response.statusCode()).isEqualTo(413);
    }
}
