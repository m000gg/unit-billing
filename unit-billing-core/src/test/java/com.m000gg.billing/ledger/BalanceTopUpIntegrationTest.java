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

package com.m000gg.billing.ledger;

import com.m000gg.billing.plugin.context.PluginExchangeRateRegistry;
import com.m000gg.billing.settings.BillingSetupDto;
import com.m000gg.billing.settings.SystemSettingService;
import com.m000gg.billing.subscribers.ApplicationUser;
import com.m000gg.billing.subscribers.ApplicationUserRepository;
import com.m000gg.plugin.api.command.balance.BalanceCharger;
import com.m000gg.plugin.api.command.balance.BalanceTopUp;
import com.m000gg.plugin.api.command.balance.ChargeRequest;
import com.m000gg.plugin.api.command.balance.topup.TopUpRequest;
import com.m000gg.plugin.api.command.balance.topup.TopUpResult;
import com.m000gg.plugin.api.command.balance.topup.TopUpStatus;
import com.m000gg.plugin.api.event.BalanceChangeDirection;
import com.m000gg.plugin.api.event.BalanceChangeType;
import com.m000gg.plugin.api.event.BalanceChanged;
import com.m000gg.plugin.api.query.fx.ExchangeRate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
@RecordApplicationEvents
public class BalanceTopUpIntegrationTest {

    private static final String TEST_FX_PLUGIN = "test-fx-plugin";

    @Autowired
    private BalanceTopUp balanceTopUp;

    @Autowired
    private BalanceCharger balanceCharger;

    @Autowired
    private ApplicationUserRepository applicationUserRepository;

    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;

    @Autowired
    private SystemSettingService systemSettingService;

    @Autowired
    private PluginExchangeRateRegistry exchangeRateRegistry;

    @Autowired
    private ApplicationEvents events;

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    private ApplicationUser usdUser;

    @BeforeEach
    void setUp() {
        if (!systemSettingService.isBaseCurrencyConfigured()) {
            BillingSetupDto billingSetupDto = new BillingSetupDto();
            billingSetupDto.setBaseCurrency("USD");
            systemSettingService.saveInitialSetup(billingSetupDto);
        }

        usdUser = createUser("topup_test_user@example.com", "100.00", "USD");
    }

    @AfterEach
    void cleanUp() {
        exchangeRateRegistry.unregister(TEST_FX_PLUGIN);
        ledgerEntryRepository.deleteAllInBatch();
        applicationUserRepository.deleteAll();
    }

    @Test
    void credit_BaseCurrency_UpdatesBalanceAndCreatesPaymentEntry() {
        String key = key();

        TopUpResult result = balanceTopUp.credit(request(usdUser.getId(), "30.00", "USD", key));

        assertThat(result.status()).isEqualTo(TopUpStatus.SUCCESS);
        assertThat(result.ledgerEntryId()).isNotNull();
        assertThat(result.creditedAmount()).isEqualByComparingTo("30.00");
        assertThat(result.creditedCurrency()).isEqualTo("USD");
        assertThat(result.exchangeRate()).isEqualByComparingTo("1");
        assertThat(balanceOf(usdUser)).isEqualByComparingTo("130.00");

        LedgerEntry entry = ledgerEntryRepository.findByIdempotencyKey(key).orElseThrow();
        assertThat(entry.getId()).isEqualTo(result.ledgerEntryId());
        assertThat(entry.getType()).isEqualTo(EntryType.PAYMENT);
        assertThat(entry.getSource()).isEqualTo(EntrySource.PLUGIN);
        assertThat(entry.getPerformedByAdmin()).isNull();
        assertThat(entry.getSubscriberId()).isEqualTo(usdUser.getId());
        assertThat(entry.getAmount()).isEqualByComparingTo("30.00");
        assertThat(entry.getAmountInBaseCurrency()).isEqualByComparingTo("30.00");
        assertThat(entry.getUserCurrency()).isEqualTo("USD");
        assertThat(entry.getBaseCurrency()).isEqualTo("USD");
        assertThat(entry.getExchangeRate()).isEqualByComparingTo("1");
        assertThat(entry.getExchangeRateSource()).isNull();

        List<BalanceChanged> published = events.stream(BalanceChanged.class).toList();
        assertThat(published).hasSize(1);
        assertThat(published.getFirst().balanceChangeType()).isEqualTo(BalanceChangeType.TOP_UP);
        assertThat(published.getFirst().balanceChangeDirection()).isEqualTo(BalanceChangeDirection.INCREASE);
    }

    @Test
    void credit_NonBaseUserCurrency_ConvertsUsingExchangeRateRegistry() {
        ApplicationUser uahUser = createUser("topup_uah_user@example.com", "0.00", "UAH");
        exchangeRateRegistry.register(TEST_FX_PLUGIN, (from, to) -> {
            if ("USD".equals(from) && "UAH".equals(to)) {
                return Optional.of(new ExchangeRate(new BigDecimal("40.00"), "NBU", Instant.now()));
            }
            return Optional.empty();
        });
        String key = key();

        TopUpResult result = balanceTopUp.credit(request(uahUser.getId(), "400.00", "UAH", key));

        assertThat(result.status()).isEqualTo(TopUpStatus.SUCCESS);
        assertThat(result.creditedAmount()).isEqualByComparingTo("400.00");
        assertThat(result.creditedCurrency()).isEqualTo("UAH");
        assertThat(result.exchangeRate()).isEqualByComparingTo("40.00");
        assertThat(balanceOf(uahUser)).isEqualByComparingTo("400.00");

        LedgerEntry entry = ledgerEntryRepository.findByIdempotencyKey(key).orElseThrow();
        assertThat(entry.getUserCurrency()).isEqualTo("UAH");
        assertThat(entry.getBaseCurrency()).isEqualTo("USD");
        assertThat(entry.getAmount()).isEqualByComparingTo("400.00");
        assertThat(entry.getAmountInBaseCurrency()).isEqualByComparingTo("10.0000");
        assertThat(entry.getExchangeRate()).isEqualByComparingTo("40.00");
        assertThat(entry.getExchangeRateSource()).isEqualTo("NBU");
    }

    @Test
    void credit_CurrencyMismatchWithSubscriber_ThrowsAndChangesNothing() {
        String key = key();

        assertThatThrownBy(() -> balanceTopUp.credit(request(usdUser.getId(), "100.00", "UAH", key)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(balanceOf(usdUser)).isEqualByComparingTo("100.00");
        assertThat(ledgerEntryRepository.findByIdempotencyKey(key)).isEmpty();
        assertThat(events.stream(BalanceChanged.class).count()).isZero();
    }

    @Test
    void credit_RepeatedKey_ReturnsSameResultAndCreditsOnce() {
        TopUpRequest req = request(usdUser.getId(), "30.00", "USD", key());

        TopUpResult first = balanceTopUp.credit(req);
        TopUpResult second = balanceTopUp.credit(req);

        assertThat(second.status()).isEqualTo(TopUpStatus.SUCCESS);
        assertThat(second.ledgerEntryId()).isEqualTo(first.ledgerEntryId());
        assertThat(second.creditedAmount()).isEqualByComparingTo(first.creditedAmount());
        assertThat(second.creditedCurrency()).isEqualTo(first.creditedCurrency());
        assertThat(second.exchangeRate()).isEqualByComparingTo(first.exchangeRate());
        assertThat(balanceOf(usdUser)).isEqualByComparingTo("130.00");
        assertThat(entriesOf(usdUser)).isEqualTo(1);
        assertThat(events.stream(BalanceChanged.class).count()).isEqualTo(1);
    }

    @Test
    void credit_SameKeyDifferentAmountOrSubscriber_Throws() {
        ApplicationUser other = createUser("topup_other_user@example.com", "50.00", "USD");
        String key = key();
        balanceTopUp.credit(request(usdUser.getId(), "30.00", "USD", key));

        assertThatThrownBy(() -> balanceTopUp.credit(request(usdUser.getId(), "40.00", "USD", key)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> balanceTopUp.credit(request(other.getId(), "30.00", "USD", key)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(balanceOf(usdUser)).isEqualByComparingTo("130.00");
        assertThat(balanceOf(other)).isEqualByComparingTo("50.00");
    }

    @Test
    void credit_KeyAlreadyUsedByCharge_ThrowsAndDoesNotCredit() {
        String key = key();
        balanceCharger.charge(new ChargeRequest(usdUser.getId(), new BigDecimal("10.00"), key, "Test plugin charge"));

        assertThatThrownBy(() -> balanceTopUp.credit(request(usdUser.getId(), "10.00", "USD", key)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(balanceOf(usdUser)).isEqualByComparingTo("90.00");
        assertThat(entriesOf(usdUser)).isEqualTo(1);
        assertThat(events.stream(BalanceChanged.class).count()).isEqualTo(1);
    }

    @Test
    void credit_UnknownSubscriber_Throws() {
        assertThatThrownBy(() -> balanceTopUp.credit(request(UUID.randomUUID(), "30.00", "USD", key())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void credit_ConcurrentRequests_AllAppliedAccurately() throws Exception {
        int tasks = 10;
        ExecutorService executor = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<TopUpResult>> futures = new ArrayList<>();
            for (int i = 0; i < tasks; i++) {
                TopUpRequest req = request(usdUser.getId(), "10.00", "USD", key());
                futures.add(executor.submit(() -> {
                    start.await();
                    return balanceTopUp.credit(req);
                }));
            }
            start.countDown();

            for (Future<TopUpResult> future : futures) {
                TopUpResult result = future.get(30, TimeUnit.SECONDS);
                assertThat(result.status()).isEqualTo(TopUpStatus.SUCCESS);
            }

            assertThat(balanceOf(usdUser)).isEqualByComparingTo("200.00");
            assertThat(entriesOf(usdUser)).isEqualTo(tasks);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void credit_ConcurrentRequestsWithSameKey_CreditOnce() throws Exception {
        int tasks = 5;
        TopUpRequest req = request(usdUser.getId(), "25.00", "USD", key());
        ExecutorService executor = Executors.newFixedThreadPool(tasks);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<TopUpResult>> futures = new ArrayList<>();
            for (int i = 0; i < tasks; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return balanceTopUp.credit(req);
                }));
            }
            start.countDown();

            Set<UUID> entryIds = new HashSet<>();
            for (Future<TopUpResult> future : futures) {
                TopUpResult result = future.get(30, TimeUnit.SECONDS);
                assertThat(result.status()).isEqualTo(TopUpStatus.SUCCESS);
                entryIds.add(result.ledgerEntryId());
            }

            assertThat(entryIds).hasSize(1);
            assertThat(entriesOf(usdUser)).isEqualTo(1);
            assertThat(balanceOf(usdUser)).isEqualByComparingTo("125.00");
        } finally {
            executor.shutdownNow();
        }
    }

    private ApplicationUser createUser(String email, String balance, String currency) {
        ApplicationUser u = new ApplicationUser();
        u.setFirstName("Test");
        u.setLastName("User");
        u.setEmail(email);
        u.setBalance(new BigDecimal(balance));
        u.setUserCurrency(currency);
        return applicationUserRepository.save(u);
    }

    private TopUpRequest request(UUID subscriberId, String amount, String currency, String key) {
        return new TopUpRequest(subscriberId, new BigDecimal(amount), currency, key, "Test plugin top-up");
    }

    private String key() {
        return "privat-bank-payment-provider:" + UUID.randomUUID();
    }

    private BigDecimal balanceOf(ApplicationUser u) {
        return applicationUserRepository.findById(u.getId()).orElseThrow().getBalance();
    }

    private long entriesOf(ApplicationUser u) {
        return ledgerEntryRepository.findAll().stream()
                .filter(e -> e.getSubscriberId().equals(u.getId()))
                .count();
    }
}
