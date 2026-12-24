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
import com.m000gg.plugin.api.command.balance.BalanceTopUp;
import com.m000gg.plugin.api.command.balance.topup.TopUpRequest;
import com.m000gg.plugin.api.command.balance.topup.TopUpResult;
import com.m000gg.plugin.api.query.fx.ExchangeRate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class DefaultBalanceTopUp implements BalanceTopUp {

    private final LedgerService ledgerService;
    private final ApplicationUserRepository applicationUserRepository;
    private final SystemSettingService systemSettingService;
    private final PluginExchangeRateRegistry exchangeRateRegistry;

    @Override
    public TopUpResult credit(TopUpRequest request) {
        Objects.requireNonNull(request, "request");

        Optional<TopUpResult> existing = ledgerService.findExistingPluginTopUp(request);
        if (existing.isPresent()) {
            return existing.get();
        }

        ApplicationUser user = applicationUserRepository.findById(request.subscriberId())
                .orElseThrow(() -> new IllegalArgumentException("Unknown subscriber: " + request.subscriberId()));

        String userCurrency = user.getUserCurrency();
        if (!userCurrency.equalsIgnoreCase(request.currency())) {
            throw new IllegalArgumentException(
                    "Top-up currency " + request.currency()
                            + " does not match subscriber currency " + userCurrency);
        }

        String baseCurrency = systemSettingService.getBaseCurrency();

        BigDecimal exchangeRate;
        String exchangeRateSource;
        if (userCurrency.equalsIgnoreCase(baseCurrency)) {
            exchangeRate = BigDecimal.ONE;
            exchangeRateSource = null;
        } else {
            ExchangeRate quote = exchangeRateRegistry.findRate(baseCurrency, userCurrency)
                    .orElseThrow(() -> new IllegalStateException(
                            "Exchange rate unavailable for " + baseCurrency + " -> " + userCurrency));
            exchangeRate = quote.rate();
            exchangeRateSource = quote.source();
        }

        return ledgerService.topUpForPlugin(
                request,
                userCurrency,
                baseCurrency,
                exchangeRate,
                exchangeRateSource
        );
    }
}
