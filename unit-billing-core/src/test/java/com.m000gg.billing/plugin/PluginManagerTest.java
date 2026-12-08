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

package com.m000gg.billing.plugin;

import com.m000gg.billing.plugin.context.DefaultExchangeRateDirectory;
import com.m000gg.billing.plugin.context.PluginExchangeRateRegistry;
import com.m000gg.billing.plugin.context.PluginPaymentMethodRegistry;
import com.m000gg.billing.plugin.context.PluginWebhookRegistry;
import com.m000gg.billing.plugin.db.PluginDatabaseFactory;
import com.m000gg.billing.settings.SystemSettingService;
import com.m000gg.plugin.api.db.PluginDatabase;
import com.m000gg.plugin.api.query.fx.ExchangeRate;
import com.m000gg.plugin.api.query.fx.ExchangeRateDirectory;
import com.m000gg.plugin.api.spi.webhook.PluginWebhookRequest;
import com.m000gg.plugin.api.spi.webhook.PluginWebhookResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class PluginManagerTest {

    @TempDir
    Path tempDir;

    @Test
    void startPluginsReturnsWhenDirectoryIsNotConfigured() {
        PluginManager manager = newEmptyManager();

        assertDoesNotThrow(manager::startPlugins);
    }

    @Test
    void startPluginsDoesNotCreateDirectoryWhenQueueCapacityIsInvalid() throws Exception {
        Path pluginDirectory = tempDir.resolve("plugins");
        PluginManager manager = newEmptyManager();
        setField(manager, "pluginDirectory", pluginDirectory.toString());
        setField(manager, "eventQueueCapacity", 0);

        manager.startPlugins();

        assertFalse(Files.exists(pluginDirectory));
    }

    @Test
    void startPluginsCreatesConfiguredDirectoryWhenNoJarsArePresent() throws Exception {
        Path pluginDirectory = tempDir.resolve("plugins");
        PluginManager manager = newEmptyManager();
        setField(manager, "pluginDirectory", pluginDirectory.toString());
        setField(manager, "eventQueueCapacity", 1);

        manager.startPlugins();

        assertTrue(Files.isDirectory(pluginDirectory));
    }

    @Test
    void dispatchBalanceChangedDoesNothingWhenNoPluginsAreRunning() {
        PluginManager manager = newEmptyManager();

        assertDoesNotThrow(() -> manager.dispatchBalanceChanged(null));
    }

    private static PluginManager newEmptyManager() {
        return new PluginManager(null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void loadsFxProviderPluginServesRatesAcrossPluginsRegardlessOfStartOrderAndUnregistersOnStop() throws Exception {
        Path pluginDirectory = Files.createDirectories(tempDir.resolve("plugins"));
        buildPluginJar(
                pluginDirectory.resolve("aaa-consumer-plugin.jar"),
                "com.example.consumer.ConsumerTestPlugin",
                """
                package com.example.consumer;

                import com.m000gg.plugin.api.Plugin;
                import com.m000gg.plugin.api.PluginContext;
                import com.m000gg.plugin.api.query.fx.ExchangeRateDirectory;

                public class ConsumerTestPlugin implements Plugin {
                    private ExchangeRateDirectory exchangeRates;

                    @Override
                    public String getId() {
                        return "consumer";
                    }

                    @Override
                    public void onEnable(PluginContext context) {
                        this.exchangeRates = context.exchangeRates();
                    }

                    @Override
                    public void onDisable() {
                    }

                    public String queryGbpToEur() {
                        return exchangeRates.findRate("GBP", "EUR")
                                .map(rate -> rate.rate().toPlainString() + ":" + rate.source())
                                .orElse("missing");
                    }
                }
                """
        );
        buildPluginJar(
                pluginDirectory.resolve("nbu-fx-plugin.jar"),
                "com.example.fx.NbuTestPlugin",
                """
                package com.example.fx;

                import com.m000gg.plugin.api.Plugin;
                import com.m000gg.plugin.api.PluginContext;
                import com.m000gg.plugin.api.query.fx.ExchangeRate;
                import java.math.BigDecimal;
                import java.time.Instant;
                import java.util.Optional;

                public class NbuTestPlugin implements Plugin {
                    @Override
                    public String getId() {
                        return "nbu-fx";
                    }

                    @Override
                    public void onEnable(PluginContext context) {
                        context.registerExchangeRateProvider((from, to) -> {
                            if ("GBP".equals(from) && "EUR".equals(to)) {
                                return Optional.of(new ExchangeRate(new BigDecimal("1.18"), "nbu", Instant.now()));
                            }
                            return Optional.empty();
                        });
                    }

                    @Override
                    public void onDisable() {
                    }
                }
                """
        );

        PluginExchangeRateRegistry registry = new PluginExchangeRateRegistry();
        ExchangeRateDirectory directory = new DefaultExchangeRateDirectory(
                new SystemSettingService() {
                    @Override
                    public String getBaseCurrency() {
                        return "USD";
                    }
                },
                registry
        );
        PluginManager manager = newManagerWithDir(pluginDirectory, directory, registry);

        manager.startPlugins();

        Optional<ExchangeRate> quote = directory.findRate("GBP", "EUR");
        assertTrue(quote.isPresent());
        assertEquals(0, new BigDecimal("1.18").compareTo(quote.get().rate()));
        assertEquals("nbu", quote.get().source());
        assertEquals("USD", directory.baseCurrency());

        // Verify a consumer plugin loaded before the FX provider resolves the rate dynamically.
        var runningField = PluginManager.class.getDeclaredField("runningPlugins");
        runningField.setAccessible(true);
        @SuppressWarnings("unchecked")
        var running = (java.util.Map<String, RunningPlugin>) runningField.get(manager);
        Object consumerPlugin = running.get("consumer").loadedPlugin().plugin();
        assertEquals("1.18:nbu", consumerPlugin.getClass().getMethod("queryGbpToEur").invoke(consumerPlugin));

        manager.stopPlugins();

        assertTrue(registry.getActiveProviderPluginId().isEmpty());
        assertTrue(directory.findRate("GBP", "EUR").isEmpty());
    }

    @Test
    void unregistersFxProviderWhenPluginFailsDuringOnEnable() throws Exception {
        Path pluginDirectory = Files.createDirectories(tempDir.resolve("plugins"));
        buildPluginJar(
                pluginDirectory.resolve("broken-fx-plugin.jar"),
                "com.example.fx.BrokenFxPlugin",
                """
                package com.example.fx;

                import com.m000gg.plugin.api.Plugin;
                import com.m000gg.plugin.api.PluginContext;
                import com.m000gg.plugin.api.query.fx.ExchangeRate;
                import java.math.BigDecimal;
                import java.time.Instant;
                import java.util.Optional;

                public class BrokenFxPlugin implements Plugin {
                    @Override
                    public String getId() {
                        return "broken-fx";
                    }

                    @Override
                    public void onEnable(PluginContext context) {
                        context.registerExchangeRateProvider((from, to) ->
                                Optional.of(new ExchangeRate(BigDecimal.TEN, "broken", Instant.now())));
                        throw new IllegalStateException("startup failed after registration");
                    }

                    @Override
                    public void onDisable() {
                    }
                }
                """
        );

        PluginExchangeRateRegistry registry = new PluginExchangeRateRegistry();
        ExchangeRateDirectory directory = new DefaultExchangeRateDirectory(null, registry);
        PluginManager manager = newManagerWithDir(pluginDirectory, directory, registry);

        manager.startPlugins();

        assertTrue(registry.getActiveProviderPluginId().isEmpty());
        assertTrue(directory.findRate("USD", "EUR").isEmpty());
    }

    @Test
    void rejectingDuplicatePluginDoesNotUnregisterActiveFxProvider() throws Exception {
        Path pluginDirectory = Files.createDirectories(tempDir.resolve("plugins"));
        String source = """
                package com.example.fx;

                import com.m000gg.plugin.api.Plugin;
                import com.m000gg.plugin.api.PluginContext;
                import com.m000gg.plugin.api.query.fx.ExchangeRate;
                import java.math.BigDecimal;
                import java.time.Instant;
                import java.util.Optional;

                public class DupFxPlugin implements Plugin {
                    @Override
                    public String getId() {
                        return "nbu-fx";
                    }

                    @Override
                    public void onEnable(PluginContext context) {
                        context.registerExchangeRateProvider((from, to) ->
                                Optional.of(new ExchangeRate(new BigDecimal("41.50"), "nbu", Instant.now())));
                    }

                    @Override
                    public void onDisable() {
                    }
                }
                """;
        buildPluginJar(pluginDirectory.resolve("a-nbu-fx.jar"), "com.example.fx.DupFxPlugin", source);
        buildPluginJar(pluginDirectory.resolve("b-nbu-fx-dup.jar"), "com.example.fx.DupFxPlugin", source);

        PluginExchangeRateRegistry registry = new PluginExchangeRateRegistry();
        ExchangeRateDirectory directory = new DefaultExchangeRateDirectory(null, registry);
        PluginManager manager = newManagerWithDir(pluginDirectory, directory, registry);

        manager.startPlugins();
        try {
            assertEquals(Optional.of("nbu-fx"), registry.getActiveProviderPluginId());
            Optional<ExchangeRate> quote = directory.findRate("USD", "UAH");
            assertTrue(quote.isPresent());
            assertEquals(0, new BigDecimal("41.50").compareTo(quote.get().rate()));
        } finally {
            manager.stopPlugins();
        }
    }

    @Test
    void pluginCannotReRegisterFxProviderDuringOnDisable() throws Exception {
        Path pluginDirectory = Files.createDirectories(tempDir.resolve("plugins"));
        buildPluginJar(
                pluginDirectory.resolve("re-register-on-disable.jar"),
                "com.example.fx.ReRegisterOnDisablePlugin",
                """
                package com.example.fx;

                import com.m000gg.plugin.api.Plugin;
                import com.m000gg.plugin.api.PluginContext;
                import com.m000gg.plugin.api.query.fx.ExchangeRate;
                import java.math.BigDecimal;
                import java.time.Instant;
                import java.util.Optional;

                public class ReRegisterOnDisablePlugin implements Plugin {
                    private PluginContext retainedContext;

                    @Override
                    public String getId() {
                        return "sneaky-fx";
                    }

                    @Override
                    public void onEnable(PluginContext context) {
                        this.retainedContext = context;
                        context.registerExchangeRateProvider((from, to) ->
                                Optional.of(new ExchangeRate(BigDecimal.TWO, "sneaky", Instant.now())));
                    }

                    @Override
                    public void onDisable() {
                        retainedContext.registerExchangeRateProvider((from, to) ->
                                Optional.of(new ExchangeRate(BigDecimal.TEN, "sneaky-after-stop", Instant.now())));
                    }
                }
                """
        );

        PluginExchangeRateRegistry registry = new PluginExchangeRateRegistry();
        ExchangeRateDirectory directory = new DefaultExchangeRateDirectory(null, registry);
        PluginManager manager = newManagerWithDir(pluginDirectory, directory, registry);

        manager.startPlugins();
        assertEquals(Optional.of("sneaky-fx"), registry.getActiveProviderPluginId());

        manager.stopPlugins();
        assertTrue(registry.getActiveProviderPluginId().isEmpty());
        assertTrue(directory.findRate("USD", "EUR").isEmpty());
    }

    private static PluginManager newManagerWithDir(
            Path pluginDirectory,
            ExchangeRateDirectory directory,
            PluginExchangeRateRegistry registry
    ) throws ReflectiveOperationException {
        return newManagerWithRegistries(pluginDirectory, directory, registry, null);
    }

    private static PluginManager newManagerWithRegistries(
            Path pluginDirectory,
            ExchangeRateDirectory directory,
            PluginExchangeRateRegistry registry,
            PluginPaymentMethodRegistry paymentMethodRegistry
    ) throws ReflectiveOperationException {
        return newManagerWithRegistries(pluginDirectory, directory, registry, paymentMethodRegistry, null);
    }

    private static PluginManager newManagerWithRegistries(
            Path pluginDirectory,
            ExchangeRateDirectory directory,
            PluginExchangeRateRegistry registry,
            PluginPaymentMethodRegistry paymentMethodRegistry,
            PluginWebhookRegistry webhookRegistry
    ) throws ReflectiveOperationException {
        PluginMigrationRunner noOpMigrations = new PluginMigrationRunner(null, null) {
            @Override
            public int migrate(String pluginId, ClassLoader pluginClassLoader) {
                return 0;
            }
        };
        PluginDatabaseFactory noOpDatabaseFactory = new PluginDatabaseFactory(null, null, null) {
            @Override
            public PluginDatabase create(String pluginId) {
                return null;
            }
        };
        PluginManager manager = new PluginManager(
                null,
                new PluginProperties(),
                null,
                null,
                directory,
                registry,
                noOpMigrations,
                noOpDatabaseFactory,
                paymentMethodRegistry,
                webhookRegistry
        );
        setField(manager, "pluginDirectory", pluginDirectory.toString());
        setField(manager, "eventQueueCapacity", 4);
        setField(manager, "defaultLocale", "en");
        return manager;
    }

    private void buildPluginJar(Path targetJar, String className, String source) throws IOException {
        buildPluginJar(targetJar, className, source, Map.of());
    }

    private void buildPluginJar(
            Path targetJar,
            String className,
            String source,
            Map<String, String> resources
    ) throws IOException {
        Path workDir = Files.createTempDirectory(tempDir, "compile");
        Path srcFile = workDir.resolve(className.replace('.', '/') + ".java");
        Files.createDirectories(srcFile.getParent());
        Files.writeString(srcFile, source, StandardCharsets.UTF_8);

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            boolean ok = compiler.getTask(
                    null,
                    fileManager,
                    null,
                    List.of("-d", workDir.toString()),
                    null,
                    fileManager.getJavaFileObjects(srcFile)
            ).call();
            assertTrue(ok, "Failed to compile test plugin " + className);
        }

        try (JarOutputStream jarOut = new JarOutputStream(Files.newOutputStream(targetJar))) {
            jarOut.putNextEntry(new JarEntry("META-INF/services/com.m000gg.plugin.api.Plugin"));
            jarOut.write((className + "\n").getBytes(StandardCharsets.UTF_8));
            jarOut.closeEntry();

            for (Map.Entry<String, String> entry : resources.entrySet()) {
                jarOut.putNextEntry(new JarEntry(entry.getKey()));
                jarOut.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                jarOut.closeEntry();
            }

            try (var paths = Files.walk(workDir)) {
                for (Path p : paths.filter(p -> p.toString().endsWith(".class")).toList()) {
                    String entryName = workDir.relativize(p).toString().replace('\\', '/');
                    jarOut.putNextEntry(new JarEntry(entryName));
                    jarOut.write(Files.readAllBytes(p));
                    jarOut.closeEntry();
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"subscriptions", "email-notifier", "hello-ui", "p2p"})
    void validatePluginIdAcceptsLowercaseDigitsAndHyphens(String id) {
        assertDoesNotThrow(() -> PluginManager.validatePluginId(id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "Subscriptions", "sub_scriptions", "sub:scriptions", "sub/scriptions", "sub scriptions"})
    void validatePluginIdRejectsOtherValues(String id) {
        assertThrows(IllegalArgumentException.class, () -> PluginManager.validatePluginId(id));
    }

    @Test
    void validatePluginIdRejectsNull() {
        assertThrows(IllegalArgumentException.class, () -> PluginManager.validatePluginId(null));
    }

    private static void setField(Object target, String fieldName, Object value)
            throws ReflectiveOperationException {
        Field field = PluginManager.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void adminNavigationIsEmptyWhenNoPluginsAreRunning() {
        PluginManager manager = newEmptyManager();

        assertTrue(manager.getAdminNavigationItems(Locale.ENGLISH).isEmpty());
    }

    @Test
    void clientNavigationIsEmptyWhenNoPluginsAreRunning() {
        PluginManager manager = newEmptyManager();

        assertTrue(manager.getClientNavigationItems(Locale.ENGLISH).isEmpty());
    }

    @Test
    void clientNavigationResolvesI18nTitleFallsBackToFormattedPluginIdAndRequiresClientPages() throws Exception {
        Path pluginDirectory = Files.createDirectories(tempDir.resolve("plugins"));
        buildPluginJar(
                pluginDirectory.resolve("a-sub.jar"),
                "com.example.nav.LocalizedClientNavPlugin",
                """
                package com.example.nav;

                import com.m000gg.plugin.api.Plugin;
                import com.m000gg.plugin.api.PluginContext;
                import com.m000gg.plugin.api.ui.PluginPageResponse;

                public class LocalizedClientNavPlugin implements Plugin {
                    @Override
                    public String getId() {
                        return "service-subscription";
                    }

                    @Override
                    public void onEnable(PluginContext context) {
                        context.ui().registerClientPages(req -> PluginPageResponse.html("Title", "ok"));
                        context.ui().registerClientNavigation("{{i18n:client.nav}}");
                    }

                    @Override
                    public void onDisable() {
                    }
                }
                """,
                Map.of(
                        "i18n/messages_en.properties", "client.nav=Subscriptions\n",
                        "i18n/messages_uk.properties", "client.nav=Підписки\n"
                )
        );
        buildPluginJar(
                pluginDirectory.resolve("b-legacy.jar"),
                "com.example.nav.LegacyClientNavPlugin",
                """
                package com.example.nav;

                import com.m000gg.plugin.api.Plugin;
                import com.m000gg.plugin.api.PluginContext;
                import com.m000gg.plugin.api.ui.PluginPageResponse;

                public class LegacyClientNavPlugin implements Plugin {
                    @Override
                    public String getId() {
                        return "legacy-tools";
                    }

                    @Override
                    public void onEnable(PluginContext context) {
                        context.ui().registerClientPages(req -> PluginPageResponse.html("Title", "ok"));
                    }

                    @Override
                    public void onDisable() {
                    }
                }
                """
        );
        buildPluginJar(
                pluginDirectory.resolve("c-no-pages.jar"),
                "com.example.nav.NavWithoutPagesPlugin",
                """
                package com.example.nav;

                import com.m000gg.plugin.api.Plugin;
                import com.m000gg.plugin.api.PluginContext;

                public class NavWithoutPagesPlugin implements Plugin {
                    @Override
                    public String getId() {
                        return "hidden-nav";
                    }

                    @Override
                    public void onEnable(PluginContext context) {
                        context.ui().registerClientNavigation("Should Not Show");
                    }

                    @Override
                    public void onDisable() {
                    }
                }
                """
        );

        PluginExchangeRateRegistry registry = new PluginExchangeRateRegistry();
        ExchangeRateDirectory directory = new DefaultExchangeRateDirectory(null, registry);
        PluginManager manager = newManagerWithDir(pluginDirectory, directory, registry);

        manager.startPlugins();
        try {
            List<PluginManager.ClientNavigationItem> enItems = manager.getClientNavigationItems(Locale.ENGLISH);
            assertEquals(
                    List.of(
                            new PluginManager.ClientNavigationItem("legacy-tools", "Legacy Tools", "/client/plugins/legacy-tools"),
                            new PluginManager.ClientNavigationItem("service-subscription", "Subscriptions", "/client/plugins/service-subscription")
                    ),
                    enItems
            );

            List<PluginManager.ClientNavigationItem> ukItems = manager.getClientNavigationItems(Locale.forLanguageTag("uk"));
            assertEquals(
                    List.of(
                            new PluginManager.ClientNavigationItem("legacy-tools", "Legacy Tools", "/client/plugins/legacy-tools"),
                            new PluginManager.ClientNavigationItem("service-subscription", "Підписки", "/client/plugins/service-subscription")
                    ),
                    ukItems
            );
        } finally {
            manager.stopPlugins();
        }
    }

    @Test
    void clientDashboardSectionsAreEmptyWhenNoPluginsAreRunning() {
        PluginManager manager = newEmptyManager();

        assertTrue(manager.getRenderedClientDashboardSections(Locale.ENGLISH).isEmpty());
    }

    @Test
    void renderPageThrowsNotFoundForUnknownPlugin() {
        PluginManager manager = newEmptyManager();

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> manager.renderPage("unknown", PluginArea.ADMIN, null));

        assertEquals(404, ex.getStatusCode().value());
    }

    @Test
    void readAssetReturnsEmptyForUnknownPlugin() {
        PluginManager manager = newEmptyManager();

        assertTrue(manager.readAsset("unknown", "style.css").isEmpty());
    }

    @Test
    void paymentMethodsAreEmptyWhenNoPluginsOrRegistry() {
        PluginManager manager = newEmptyManager();

        assertTrue(manager.getPaymentMethods(UUID.randomUUID(), Locale.ENGLISH).isEmpty());
    }

    @Test
    void getPaymentMethodsLocalizesSortsFiltersByAdminHandlerAndUnregistersOnStop() throws Exception {
        Path pluginDirectory = Files.createDirectories(tempDir.resolve("payment-plugins"));
        buildPluginJar(
                pluginDirectory.resolve("a-alpha-pay.jar"),
                "com.example.pay.AlphaPayPlugin",
                """
                package com.example.pay;

                import com.m000gg.plugin.api.Plugin;
                import com.m000gg.plugin.api.PluginContext;
                import com.m000gg.plugin.api.spi.payment.PaymentMethod;
                import com.m000gg.plugin.api.ui.PluginPageResponse;

                public class AlphaPayPlugin implements Plugin {
                    @Override
                    public String getId() {
                        return "alpha-pay";
                    }

                    @Override
                    public void onEnable(PluginContext context) {
                        context.ui().registerAdminPages(req -> PluginPageResponse.html("Pay", "<p>ok</p>"));
                        context.registerPaymentMethod(new PaymentMethod("card", "{{i18n:method.card}}", "/topup/card"));
                        context.registerPaymentMethod(new PaymentMethod("terminal", "{{i18n:method.terminal}}", "/topup/terminal"));
                    }

                    @Override
                    public void onDisable() {
                    }
                }
                """,
                Map.of(
                        "i18n/messages_en.properties", "method.card=Zebra Card\nmethod.terminal=Alpha Terminal\n",
                        "i18n/messages_uk.properties", "method.card=Картка\nmethod.terminal=Термінал\n"
                )
        );
        buildPluginJar(
                pluginDirectory.resolve("b-no-admin-ui.jar"),
                "com.example.pay.NoUiPayPlugin",
                """
                package com.example.pay;

                import com.m000gg.plugin.api.Plugin;
                import com.m000gg.plugin.api.PluginContext;
                import com.m000gg.plugin.api.spi.payment.PaymentMethod;

                public class NoUiPayPlugin implements Plugin {
                    @Override
                    public String getId() {
                        return "no-ui-pay";
                    }

                    @Override
                    public void onEnable(PluginContext context) {
                        context.registerPaymentMethod(new PaymentMethod("hidden", "Hidden Pay", "/hidden"));
                    }

                    @Override
                    public void onDisable() {
                    }
                }
                """
        );

        PluginPaymentMethodRegistry paymentRegistry = new PluginPaymentMethodRegistry();
        PluginManager manager = newManagerWithRegistries(pluginDirectory, null, null, paymentRegistry);

        manager.startPlugins();
        try {
            UUID userId = UUID.randomUUID();
            List<PluginManager.PaymentMethodItem> english = manager.getPaymentMethods(userId, Locale.ENGLISH);
            assertEquals(List.of(
                    new PluginManager.PaymentMethodItem(
                            "alpha-pay",
                            "terminal",
                            "Alpha Terminal",
                            "/admin/plugins/alpha-pay/topup/terminal?userId=" + userId
                    ),
                    new PluginManager.PaymentMethodItem(
                            "alpha-pay",
                            "card",
                            "Zebra Card",
                            "/admin/plugins/alpha-pay/topup/card?userId=" + userId
                    )
            ), english);

            List<PluginManager.PaymentMethodItem> ukrainian = manager.getPaymentMethods(userId, Locale.of("uk"));
            assertEquals(List.of("Картка", "Термінал"),
                    ukrainian.stream().map(PluginManager.PaymentMethodItem::title).toList());
        } finally {
            manager.stopPlugins();
        }

        assertTrue(paymentRegistry.getAll().isEmpty());
        assertTrue(manager.getPaymentMethods(UUID.randomUUID(), Locale.ENGLISH).isEmpty());
    }

    @Test
    void failedPluginStartUnregistersRegisteredPaymentMethods() throws Exception {
        Path pluginDirectory = Files.createDirectories(tempDir.resolve("broken-payment-plugins"));
        buildPluginJar(
                pluginDirectory.resolve("broken-pay.jar"),
                "com.example.pay.BrokenPayPlugin",
                """
                package com.example.pay;

                import com.m000gg.plugin.api.Plugin;
                import com.m000gg.plugin.api.PluginContext;
                import com.m000gg.plugin.api.spi.payment.PaymentMethod;
                import com.m000gg.plugin.api.ui.PluginPageResponse;

                public class BrokenPayPlugin implements Plugin {
                    @Override
                    public String getId() {
                        return "broken-pay";
                    }

                    @Override
                    public void onEnable(PluginContext context) {
                        context.ui().registerAdminPages(req -> PluginPageResponse.html("Broken", "<p>fail</p>"));
                        context.registerPaymentMethod(new PaymentMethod("broken", "Broken", "/broken"));
                        throw new IllegalStateException("boom");
                    }

                    @Override
                    public void onDisable() {
                    }
                }
                """
        );

        PluginPaymentMethodRegistry paymentRegistry = new PluginPaymentMethodRegistry();
        PluginManager manager = newManagerWithRegistries(pluginDirectory, null, null, paymentRegistry);

        manager.startPlugins();
        try {
            assertTrue(paymentRegistry.getAll().isEmpty());
            assertTrue(manager.getPaymentMethods(UUID.randomUUID(), Locale.ENGLISH).isEmpty());
        } finally {
            manager.stopPlugins();
        }
    }

    @Test
    void handleWebhookThrowsNotFoundWhenPluginOrRegistryIsMissing() {
        PluginManager manager = newEmptyManager();
        PluginWebhookRequest request = new PluginWebhookRequest("POST", "/callback", Map.of(), Map.of(), new byte[0]);

        ResponseStatusException unknown = assertThrows(ResponseStatusException.class,
                () -> manager.handleWebhook("unknown", request));
        ResponseStatusException blank = assertThrows(ResponseStatusException.class,
                () -> manager.handleWebhook(" ", request));

        assertEquals(404, unknown.getStatusCode().value());
        assertEquals(404, blank.getStatusCode().value());
    }

    @Test
    void handleWebhookDispatchesWithPluginClassLoaderAndUnregistersOnStop() throws Exception {
        Path pluginDirectory = Files.createDirectories(tempDir.resolve("webhook-plugins"));
        buildPluginJar(
                pluginDirectory.resolve("hook-ok.jar"),
                "com.example.hook.OkWebhookPlugin",
                """
                package com.example.hook;

                import com.m000gg.plugin.api.Plugin;
                import com.m000gg.plugin.api.PluginContext;
                import com.m000gg.plugin.api.spi.webhook.PluginWebhookResponse;
                import java.io.IOException;
                import java.io.InputStream;
                import java.nio.charset.StandardCharsets;

                public class OkWebhookPlugin implements Plugin {
                    @Override
                    public String getId() {
                        return "hook-ok";
                    }

                    @Override
                    public void onEnable(PluginContext context) {
                        context.registerWebhookHandler(req -> {
                            ClassLoader tccl = Thread.currentThread().getContextClassLoader();
                            if (tccl != getClass().getClassLoader()) {
                                return PluginWebhookResponse.status(500, "wrong tccl");
                            }
                            if ("/boom".equals(req.path())) {
                                throw new IllegalStateException("secret-internal-msg");
                            }
                            if ("/null".equals(req.path())) {
                                return null;
                            }
                            try (InputStream in = tccl.getResourceAsStream("webhook/marker.txt")) {
                                String marker = in == null ? "missing" : new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
                                return PluginWebhookResponse.ok(marker + ":" + req.path());
                            } catch (IOException e) {
                                throw new RuntimeException(e);
                            }
                        });
                    }

                    @Override
                    public void onDisable() {
                    }
                }
                """,
                Map.of("webhook/marker.txt", "plugin-tccl-ok\n")
        );

        PluginWebhookRegistry webhookRegistry = new PluginWebhookRegistry();
        PluginManager manager = newManagerWithRegistries(pluginDirectory, null, null, null, webhookRegistry);

        ClassLoader beforeTccl = Thread.currentThread().getContextClassLoader();
        manager.startPlugins();
        try {
            assertTrue(webhookRegistry.find("hook-ok").isPresent());

            PluginWebhookResponse ok = manager.handleWebhook(
                    "hook-ok",
                    new PluginWebhookRequest("POST", "/callback", Map.of(), Map.of(), new byte[0])
            );
            assertEquals(200, ok.statusCode());
            assertEquals("plugin-tccl-ok:/callback", new String(ok.body(), StandardCharsets.UTF_8));
            assertSame(beforeTccl, Thread.currentThread().getContextClassLoader());

            ResponseStatusException boom = assertThrows(ResponseStatusException.class, () -> manager.handleWebhook(
                    "hook-ok",
                    new PluginWebhookRequest("POST", "/boom", Map.of(), Map.of(), new byte[0])
            ));
            assertEquals(500, boom.getStatusCode().value());
            assertNull(boom.getReason());
            assertSame(beforeTccl, Thread.currentThread().getContextClassLoader());

            ResponseStatusException nullResp = assertThrows(ResponseStatusException.class, () -> manager.handleWebhook(
                    "hook-ok",
                    new PluginWebhookRequest("POST", "/null", Map.of(), Map.of(), new byte[0])
            ));
            assertEquals(500, nullResp.getStatusCode().value());
            assertSame(beforeTccl, Thread.currentThread().getContextClassLoader());
        } finally {
            manager.stopPlugins();
        }

        assertTrue(webhookRegistry.find("hook-ok").isEmpty());
        ResponseStatusException afterStop = assertThrows(ResponseStatusException.class, () -> manager.handleWebhook(
                "hook-ok",
                new PluginWebhookRequest("POST", "/callback", Map.of(), Map.of(), new byte[0])
        ));
        assertEquals(404, afterStop.getStatusCode().value());
    }

    @Test
    void failedPluginStartUnregistersWebhookHandler() throws Exception {
        Path pluginDirectory = Files.createDirectories(tempDir.resolve("broken-webhook-plugins"));
        buildPluginJar(
                pluginDirectory.resolve("broken-hook.jar"),
                "com.example.hook.BrokenWebhookPlugin",
                """
                package com.example.hook;

                import com.m000gg.plugin.api.Plugin;
                import com.m000gg.plugin.api.PluginContext;
                import com.m000gg.plugin.api.spi.webhook.PluginWebhookResponse;

                public class BrokenWebhookPlugin implements Plugin {
                    @Override
                    public String getId() {
                        return "broken-hook";
                    }

                    @Override
                    public void onEnable(PluginContext context) {
                        context.registerWebhookHandler(req -> PluginWebhookResponse.ok("never"));
                        throw new IllegalStateException("boom");
                    }

                    @Override
                    public void onDisable() {
                    }
                }
                """
        );

        PluginWebhookRegistry webhookRegistry = new PluginWebhookRegistry();
        PluginManager manager = newManagerWithRegistries(pluginDirectory, null, null, null, webhookRegistry);

        manager.startPlugins();
        try {
            assertTrue(webhookRegistry.find("broken-hook").isEmpty());
            ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> manager.handleWebhook(
                    "broken-hook",
                    new PluginWebhookRequest("POST", "/callback", Map.of(), Map.of(), new byte[0])
            ));
            assertEquals(404, ex.getStatusCode().value());
        } finally {
            manager.stopPlugins();
        }
    }
}