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

import com.m000gg.billing.settings.SystemSettingService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PluginWebhookIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    private static Path pluginTempRoot;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws IOException {
        Path pluginDir = preparePluginDirectory();
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("unitbilling.configuration.plugins.directory", pluginDir::toString);
    }

    @AfterAll
    static void cleanPluginDirectory() throws IOException {
        if (pluginTempRoot != null && Files.exists(pluginTempRoot)) {
            try (var walk = Files.walk(pluginTempRoot)) {
                for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(p);
                }
            }
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SystemSettingService systemSettingService;

    @Test
    void unauthenticatedFormPostWithoutCsrf_ReachesPluginAndPreservesParamsHeadersAndBody() throws Exception {
        String formBody = "data=payload123&signature=sig456&tag=f";

        mockMvc.perform(post("/webhooks/plugins/mock-webhook/callback")
                        .queryParam("tag", "q")
                        .header("X-Signature", "hdr-789")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content(formBody))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string(containsString("path=/callback")))
                .andExpect(content().string(containsString("data=payload123")))
                .andExpect(content().string(containsString("sig=sig456")))
                .andExpect(content().string(containsString("tag=[q, f]")))
                .andExpect(content().string(containsString("hdr=hdr-789")))
                .andExpect(content().string(containsString("raw=" + formBody)));
    }

    @Test
    void rootWebhookPathWithRawJsonBody_ReachesPluginWithSlashPath() throws Exception {
        String json = "{\"status\":\"paid\"}";

        mockMvc.perform(post("/webhooks/plugins/mock-webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().string("{\"path\":\"/\",\"body\":" + json + "}"));
    }

    @Test
    void pluginForbiddenStatus_Propagates403() throws Exception {
        mockMvc.perform(post("/webhooks/plugins/mock-webhook/bad-sig")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("tampered"))
                .andExpect(status().isForbidden())
                .andExpect(content().string("bad signature"));
    }

    @Test
    void unknownPlugin_Returns404() throws Exception {
        mockMvc.perform(post("/webhooks/plugins/unknown-plugin/callback")
                        .content("ok"))
                .andExpect(status().isNotFound());
    }

    @Test
    void oversizedBody_Returns413() throws Exception {
        byte[] oversized = new byte[1024 * 1024 + 1];

        mockMvc.perform(post("/webhooks/plugins/mock-webhook/callback")
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .content(oversized))
                .andExpect(status().isContentTooLarge());
    }

    @Test
    void pluginException_Returns500WithoutLeakingDetails() throws Exception {
        mockMvc.perform(post("/webhooks/plugins/mock-webhook/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().string(not(containsString("secret-stack-info"))));
    }

    @Test
    @WithMockUser(username = "admin@example.com", roles = "ADMIN")
    void authenticatedAdminWebhook_NotRedirectedBySetupInterceptor() throws Exception {
        assertThat(systemSettingService.isBaseCurrencyConfigured()).isFalse();

        mockMvc.perform(post("/webhooks/plugins/mock-webhook/callback")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("data=ping"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data=ping")));
    }

    @Test
    void protectedAdminEndpoint_StillRequiresAuthAndCsrf() throws Exception {
        mockMvc.perform(post("/admin/users/{id}/topup", UUID.randomUUID())
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    @WithMockUser(username = "admin@example.com", roles = "ADMIN")
    void protectedAdminPostWithoutCsrf_StillRejected() throws Exception {
        mockMvc.perform(post("/admin/users/{id}/topup", UUID.randomUUID()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    private static synchronized Path preparePluginDirectory() throws IOException {
        if (pluginTempRoot == null) {
            pluginTempRoot = Files.createTempDirectory("webhook-integration");
            Path pluginsDir = Files.createDirectories(pluginTempRoot.resolve("plugins"));
            Path compileDir = Files.createDirectories(pluginTempRoot.resolve("compile"));
            String className = "com.example.mockhook.MockWebhookPlugin";
            String source = """
                    package com.example.mockhook;

                    import com.m000gg.plugin.api.Plugin;
                    import com.m000gg.plugin.api.PluginContext;
                    import com.m000gg.plugin.api.spi.webhook.PluginWebhookResponse;
                    import java.util.List;

                    public class MockWebhookPlugin implements Plugin {
                        @Override
                        public String getId() {
                            return "mock-webhook";
                        }

                        @Override
                        public void onEnable(PluginContext context) {
                            context.registerWebhookHandler(req -> {
                                if ("/bad-sig".equals(req.path())) {
                                    return PluginWebhookResponse.forbidden("bad signature");
                                }
                                if ("/boom".equals(req.path())) {
                                    throw new IllegalStateException("secret-stack-info");
                                }
                                if ("/".equals(req.path())) {
                                    return PluginWebhookResponse.status(
                                            200,
                                            "application/json",
                                            "{\\"path\\":\\"/\\",\\"body\\":" + req.bodyAsString() + "}"
                                    );
                                }
                                String response = "path=" + req.path()
                                        + "|data=" + req.parameter("data").orElse("")
                                        + "|sig=" + req.parameter("signature").orElse("")
                                        + "|tag=" + req.parameters().getOrDefault("tag", List.of())
                                        + "|hdr=" + req.header("X-Signature").orElse("")
                                        + "|raw=" + req.bodyAsString();
                                return PluginWebhookResponse.ok(response);
                            });
                        }

                        @Override
                        public void onDisable() {
                        }
                    }
                    """;

            Path srcFile = compileDir.resolve(className.replace('.', '/') + ".java");
            Files.createDirectories(srcFile.getParent());
            Files.writeString(srcFile, source, StandardCharsets.UTF_8);

            JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
            try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
                boolean ok = compiler.getTask(
                        null,
                        fileManager,
                        null,
                        List.of("-d", compileDir.toString()),
                        null,
                        fileManager.getJavaFileObjects(srcFile)
                ).call();
                if (!ok) {
                    throw new IllegalStateException("Failed to compile test webhook plugin");
                }
            }

            try (JarOutputStream jarOut = new JarOutputStream(Files.newOutputStream(pluginsDir.resolve("mock-webhook.jar")))) {
                jarOut.putNextEntry(new JarEntry("META-INF/services/com.m000gg.plugin.api.Plugin"));
                jarOut.write((className + "\n").getBytes(StandardCharsets.UTF_8));
                jarOut.closeEntry();

                try (var paths = Files.walk(compileDir)) {
                    for (Path p : paths.filter(p -> p.toString().endsWith(".class")).toList()) {
                        String entryName = compileDir.relativize(p).toString().replace('\\', '/');
                        jarOut.putNextEntry(new JarEntry(entryName));
                        jarOut.write(Files.readAllBytes(p));
                        jarOut.closeEntry();
                    }
                }
            }
        }
        return pluginTempRoot.resolve("plugins");
    }
}
