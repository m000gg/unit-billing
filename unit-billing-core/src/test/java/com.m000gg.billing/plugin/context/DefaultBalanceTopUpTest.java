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

package com.m000gg.billing.plugin.context;

import com.m000gg.billing.ledger.LedgerService;
import com.m000gg.billing.settings.SystemSettingService;
import com.m000gg.billing.subscribers.ApplicationUser;
import com.m000gg.billing.subscribers.ApplicationUserRepository;
import com.m000gg.plugin.api.command.balance.topup.TopUpRequest;
import com.m000gg.plugin.api.command.balance.topup.TopUpResult;
import com.m000gg.plugin.api.command.balance.topup.TopUpStatus;
import com.m000gg.plugin.api.query.fx.ExchangeRate;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DefaultBalanceTopUpTest {

    @Test
    void credit_whenUserCurrencyEqualsBaseCurrency_usesOneWithoutCallingExchangeRateRegistry() {
        UUID userId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();
        ApplicationUser user = user(userId, "USD");
        AtomicBoolean fxCalled = new AtomicBoolean(false);

        RecordingLedgerService ledgerService = new RecordingLedgerService(entryId);
        PluginExchangeRateRegistry registry = new PluginExchangeRateRegistry() {
            @Override
            public Optional<ExchangeRate> findRate(String fromCurrency, String toCurrency) {
                fxCalled.set(true);
                return Optional.empty();
            }
        };

        DefaultBalanceTopUp topUp = new DefaultBalanceTopUp(
                ledgerService,
                userRepoReturning(user),
                baseCurrencyService("USD"),
                registry
        );

        TopUpResult result = topUp.credit(new TopUpRequest(
                userId, new BigDecimal("100.00"), "USD", "privat-bank:1", "Top up"
        ));

        assertThat(fxCalled).isFalse();
        assertThat(result.status()).isEqualTo(TopUpStatus.SUCCESS);
        assertThat(result.ledgerEntryId()).isEqualTo(entryId);
        assertThat(result.creditedCurrency()).isEqualTo("USD");
        assertThat(result.exchangeRate()).isEqualByComparingTo("1");
        assertThat(ledgerService.capturedBaseCurrency).isEqualTo("USD");
        assertThat(ledgerService.capturedExchangeRate).isEqualByComparingTo("1");
        assertThat(ledgerService.capturedExchangeRateSource).isNull();
    }

    @Test
    void credit_whenUserCurrencyDiffersFromBaseCurrency_fetchesRateFromRegistry() {
        UUID userId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();
        ApplicationUser user = user(userId, "UAH");

        RecordingLedgerService ledgerService = new RecordingLedgerService(entryId);
        PluginExchangeRateRegistry registry = new PluginExchangeRateRegistry();
        registry.register("nbu", (from, to) -> {
            if ("USD".equals(from) && "UAH".equals(to)) {
                return Optional.of(new ExchangeRate(new BigDecimal("40.00"), "NBU", Instant.now()));
            }
            return Optional.empty();
        });

        DefaultBalanceTopUp topUp = new DefaultBalanceTopUp(
                ledgerService,
                userRepoReturning(user),
                baseCurrencyService("USD"),
                registry
        );

        TopUpResult result = topUp.credit(new TopUpRequest(
                userId, new BigDecimal("400.00"), "UAH", "privat-bank:2", "UAH top up"
        ));

        assertThat(result.exchangeRate()).isEqualByComparingTo("40.00");
        assertThat(ledgerService.capturedBaseCurrency).isEqualTo("USD");
        assertThat(ledgerService.capturedExchangeRateSource).isEqualTo("NBU");
    }

    @Test
    void credit_whenUserCurrencyDiffersAndRateMissing_throwsIllegalStateException() {
        UUID userId = UUID.randomUUID();
        ApplicationUser user = user(userId, "UAH");

        DefaultBalanceTopUp topUp = new DefaultBalanceTopUp(
                new RecordingLedgerService(UUID.randomUUID()),
                userRepoReturning(user),
                baseCurrencyService("USD"),
                new PluginExchangeRateRegistry()
        );

        assertThatThrownBy(() -> topUp.credit(new TopUpRequest(
                userId, new BigDecimal("400.00"), "UAH", "privat-bank:3", "Missing rate"
        ))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void credit_whenRequestCurrencyDiffersFromUserCurrency_throwsIllegalArgumentException() {
        UUID userId = UUID.randomUUID();
        ApplicationUser user = user(userId, "EUR");

        DefaultBalanceTopUp topUp = new DefaultBalanceTopUp(
                new RecordingLedgerService(UUID.randomUUID()),
                userRepoReturning(user),
                baseCurrencyService("USD"),
                new PluginExchangeRateRegistry()
        );

        assertThatThrownBy(() -> topUp.credit(new TopUpRequest(
                userId, new BigDecimal("100.00"), "UAH", "privat-bank:4", "Mismatch"
        ))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void credit_whenIdempotentEntryExists_returnsImmediatelyWithoutFxOrUserLookup() {
        UUID userId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();
        TopUpResult existing = new TopUpResult(
                TopUpStatus.SUCCESS, entryId, new BigDecimal("50.00"), "UAH", new BigDecimal("40.00")
        );

        LedgerService ledgerService = new LedgerService() {
            @Override
            public Optional<TopUpResult> findExistingPluginTopUp(TopUpRequest request) {
                return Optional.of(existing);
            }
        };

        DefaultBalanceTopUp topUp = new DefaultBalanceTopUp(
                ledgerService,
                userRepoReturning(null),
                baseCurrencyService("USD"),
                new PluginExchangeRateRegistry()
        );

        TopUpResult result = topUp.credit(new TopUpRequest(
                userId, new BigDecimal("50.00"), "UAH", "privat-bank:5", "Retry"
        ));

        assertThat(result).isEqualTo(existing);
    }

    private static ApplicationUser user(UUID id, String currency) {
        ApplicationUser user = new ApplicationUser();
        user.setId(id);
        user.setUserCurrency(currency);
        return user;
    }

    private static ApplicationUserRepository userRepoReturning(ApplicationUser user) {
        return (ApplicationUserRepository) Proxy.newProxyInstance(
                ApplicationUserRepository.class.getClassLoader(),
                new Class<?>[]{ApplicationUserRepository.class},
                (proxy, method, args) -> {
                    if ("findById".equals(method.getName())) {
                        return Optional.ofNullable(user);
                    }
                    throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                }
        );
    }

    private static SystemSettingService baseCurrencyService(String baseCurrency) {
        return new SystemSettingService() {
            @Override
            public String getBaseCurrency() {
                return baseCurrency;
            }
        };
    }

    private static final class RecordingLedgerService extends LedgerService {
        private final UUID entryId;
        private String capturedBaseCurrency;
        private BigDecimal capturedExchangeRate;
        private String capturedExchangeRateSource;

        private RecordingLedgerService(UUID entryId) {
            this.entryId = entryId;
        }

        @Override
        public Optional<TopUpResult> findExistingPluginTopUp(TopUpRequest request) {
            return Optional.empty();
        }

        @Override
        public TopUpResult topUpForPlugin(
                TopUpRequest request,
                String expectedUserCurrency,
                String baseCurrency,
                BigDecimal exchangeRate,
                String exchangeRateSource
        ) {
            this.capturedBaseCurrency = baseCurrency;
            this.capturedExchangeRate = exchangeRate;
            this.capturedExchangeRateSource = exchangeRateSource;
            return new TopUpResult(
                    TopUpStatus.SUCCESS,
                    entryId,
                    request.amount(),
                    expectedUserCurrency,
                    exchangeRate
            );
        }
    }
}
