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

package com.m000gg.plugin.api.command.balance.topup;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * Result of {@link BalanceTopUp#credit(TopUpRequest)}.
 *
 * @param status           the outcome of the top-up
 * @param ledgerEntryId    id of the ledger entry created (or matched by idempotency key)
 * @param creditedAmount   actual amount credited in the subscriber's currency
 * @param creditedCurrency currency code of {@code creditedAmount}
 * @param exchangeRate     exchange rate applied between {@code creditedCurrency} and
 *                         the platform base currency
 */
public record TopUpResult(TopUpStatus status, UUID ledgerEntryId, BigDecimal creditedAmount, String creditedCurrency, BigDecimal exchangeRate) {

    public TopUpResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(ledgerEntryId, "ledgerEntryId");
        Objects.requireNonNull(creditedAmount, "creditedAmount");
        Objects.requireNonNull(creditedCurrency, "creditedCurrency");
        Objects.requireNonNull(exchangeRate, "exchangeRate");
    }
}
