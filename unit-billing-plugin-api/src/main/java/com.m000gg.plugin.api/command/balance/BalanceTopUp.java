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

package com.m000gg.plugin.api.command.balance;

import com.m000gg.plugin.api.command.balance.topup.TopUpRequest;
import com.m000gg.plugin.api.command.balance.topup.TopUpResult;
import com.m000gg.plugin.api.command.balance.topup.TopUpStatus;

public interface BalanceTopUp {


    /**
     * Credits the subscriber's balance by the requested amount.
     * <p>
     * The call is idempotent: repeating it with the same idempotency key returns
     * {@link TopUpStatus#SUCCESS} with the id and details of the entry created by
     * the first call. The balance is not credited again and no second
     * balance-change event is published.
     * <p>
     * The call is thread-safe: concurrent top-ups for one subscriber are processed
     * one after another. The top-up runs in its own transaction and is committed
     * when this method returns.
     *
     * @param request the top-up to perform
     * @return the outcome containing {@link TopUpStatus#SUCCESS}, the ledger entry id,
     *         the credited amount and currency, and the applied exchange rate
     * @throws IllegalArgumentException if the subscriber does not exist, the currency
     *         is unsupported or incompatible with the subscriber's account, or the
     *         idempotency key was already used with a different subscriber or amount
     * @throws IllegalStateException if a required exchange rate to the platform base
     *         currency is unavailable
     */
    TopUpResult credit(TopUpRequest request);
}
