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

package com.m000gg.billing.web.admin;

import com.m000gg.billing.identity.Admin;
import com.m000gg.billing.identity.AdminRepository;
import com.m000gg.billing.plugin.PluginManager;
import com.m000gg.billing.settings.BillingSetupDto;
import com.m000gg.billing.settings.SystemSettingService;
import com.m000gg.billing.subscribers.ApplicationUser;
import com.m000gg.billing.subscribers.ApplicationUserRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AdminTopUpPaymentMethodIntegrationTest {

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
    private ApplicationUserRepository applicationUserRepository;

    @Autowired
    private AdminRepository adminRepository;

    @Autowired
    private SystemSettingService systemSettingService;

    private ApplicationUser user;

    @BeforeEach
    void setUp() {
        if (!systemSettingService.isBaseCurrencyConfigured()) {
            BillingSetupDto setupDto = new BillingSetupDto();
            setupDto.setBaseCurrency("USD");
            systemSettingService.saveInitialSetup(setupDto);
        }

        user = new ApplicationUser();
        user.setFirstName("John");
        user.setLastName("Doe");
        user.setEmail("topup_pm_user@example.com");
        user.setBalance(BigDecimal.valueOf(100));
        user.setUserCurrency("USD");
        user = applicationUserRepository.save(user);

        Admin admin = new Admin();
        admin.setEmail("topup_pm_admin@example.com");
        admin.setPassword("test-password-hash");
        adminRepository.save(admin);
    }

    @AfterEach
    void cleanUp() {
        applicationUserRepository.deleteAll();
        adminRepository.deleteAll();
    }

    @Test
    @WithMockUser(username = "topup_pm_admin@example.com", roles = "ADMIN")
    void showTopUpPage_RendersRegisteredPaymentProviderOption() throws Exception {
        String expectedHref = "/admin/plugins/mock-liqpay/checkout?userId=" + user.getId();

        mockMvc.perform(get("/admin/users/{id}/topup", user.getId()))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/topup"))
                .andExpect(model().attribute("paymentMethods", contains(
                        new PluginManager.PaymentMethodItem("mock-liqpay", "card", "Mock LiqPay", expectedHref)
                )))
                .andExpect(content().string(containsString("id=\"paymentMethodSelect\"")))
                .andExpect(content().string(containsString("value=\"" + expectedHref + "\"")))
                .andExpect(content().string(containsString(">Mock LiqPay</option>")))
                .andExpect(content().string(not(containsString("payment-method-empty"))));
    }

    @Test
    @WithMockUser(username = "topup_pm_admin@example.com", roles = "ADMIN")
    void postTopUpValidationError_KeepsPaymentProvidersInModel() throws Exception {
        String expectedHref = "/admin/plugins/mock-liqpay/checkout?userId=" + user.getId();

        mockMvc.perform(post("/admin/users/{id}/topup", user.getId())
                        .with(csrf())
                        .param("amount", "-10")
                        .param("amountInBaseCurrency", "-10")
                        .param("exchangeRate", "1")
                        .param("userCurrency", "USD")
                        .param("baseCurrency", "USD"))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/topup"))
                .andExpect(model().attributeHasFieldErrors("topUpRequest", "amount"))
                .andExpect(model().attribute("paymentMethods", contains(
                        new PluginManager.PaymentMethodItem("mock-liqpay", "card", "Mock LiqPay", expectedHref)
                )))
                .andExpect(content().string(containsString("value=\"" + expectedHref + "\"")));
    }

    private static synchronized Path preparePluginDirectory() throws IOException {
        if (pluginTempRoot == null) {
            pluginTempRoot = Files.createTempDirectory("topup-pm-integration");
            Path pluginsDir = Files.createDirectories(pluginTempRoot.resolve("plugins"));
            Path compileDir = Files.createDirectories(pluginTempRoot.resolve("compile"));
            String className = "com.example.mockpay.MockLiqPayPlugin";
            String source = """
                    package com.example.mockpay;

                    import com.m000gg.plugin.api.Plugin;
                    import com.m000gg.plugin.api.PluginContext;
                    import com.m000gg.plugin.api.spi.payment.PaymentMethod;
                    import com.m000gg.plugin.api.ui.PluginPageResponse;

                    public class MockLiqPayPlugin implements Plugin {
                        @Override
                        public String getId() {
                            return "mock-liqpay";
                        }

                        @Override
                        public void onEnable(PluginContext context) {
                            context.ui().registerAdminPages(req -> PluginPageResponse.html("Pay", "<p>ok</p>"));
                            context.registerPaymentMethod(new PaymentMethod("card", "{{i18n:pay.name}}", "/checkout"));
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
                    throw new IllegalStateException("Failed to compile test payment plugin");
                }
            }

            Map<String, String> resources = Map.of("i18n/messages_en.properties", "pay.name=Mock LiqPay\n");
            try (JarOutputStream jarOut = new JarOutputStream(Files.newOutputStream(pluginsDir.resolve("mock-liqpay.jar")))) {
                jarOut.putNextEntry(new JarEntry("META-INF/services/com.m000gg.plugin.api.Plugin"));
                jarOut.write((className + "\n").getBytes(StandardCharsets.UTF_8));
                jarOut.closeEntry();

                for (Map.Entry<String, String> entry : resources.entrySet()) {
                    jarOut.putNextEntry(new JarEntry(entry.getKey()));
                    jarOut.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                    jarOut.closeEntry();
                }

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
