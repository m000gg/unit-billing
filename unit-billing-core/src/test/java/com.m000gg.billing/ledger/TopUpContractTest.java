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

import com.m000gg.plugin.api.command.balance.topup.TopUpRequest;
import com.m000gg.plugin.api.command.balance.topup.TopUpResult;
import com.m000gg.plugin.api.command.balance.topup.TopUpStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TopUpContractTest {

    @Test
    void topUpRequest_normalizesCurrencyAndAcceptsValidInput() {
        UUID subscriberId = UUID.randomUUID();

        TopUpRequest request = new TopUpRequest(
                subscriberId,
                new BigDecimal("125.50"),
                " uah ",
                "privat-bank:inv-1",
                "Invoice top-up"
        );

        assertThat(request.currency()).isEqualTo("UAH");
        assertThat(request.amount()).isEqualByComparingTo("125.50");
    }

    @Test
    void topUpRequest_rejectsInvalidAmountScaleOrZero() {
        UUID subscriberId = UUID.randomUUID();

        assertThatThrownBy(() -> new TopUpRequest(
                subscriberId, BigDecimal.ZERO, "UAH", "privat-bank:1", "desc"
        )).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> new TopUpRequest(
                subscriberId, new BigDecimal("-10.00"), "UAH", "privat-bank:1", "desc"
        )).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> new TopUpRequest(
                subscriberId, new BigDecimal("10.123"), "UAH", "privat-bank:1", "desc"
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void topUpRequest_rejectsInvalidCurrencyOrIdempotencyKey() {
        UUID subscriberId = UUID.randomUUID();
        String tooLongKey = "k".repeat(256);

        assertThatThrownBy(() -> new TopUpRequest(
                subscriberId, new BigDecimal("10.00"), "UA", "privat-bank:1", "desc"
        )).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> new TopUpRequest(
                subscriberId, new BigDecimal("10.00"), "U1H", "privat-bank:1", "desc"
        )).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> new TopUpRequest(
                subscriberId, new BigDecimal("10.00"), "UAH", "   ", "desc"
        )).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> new TopUpRequest(
                subscriberId, new BigDecimal("10.00"), "UAH", tooLongKey, "desc"
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void topUpRequest_rejectsNullFields() {
        UUID subscriberId = UUID.randomUUID();

        assertThatThrownBy(() -> new TopUpRequest(
                null, new BigDecimal("10.00"), "UAH", "privat-bank:1", "desc"
        )).isInstanceOf(NullPointerException.class);

        assertThatThrownBy(() -> new TopUpRequest(
                subscriberId, null, "UAH", "privat-bank:1", "desc"
        )).isInstanceOf(NullPointerException.class);

        assertThatThrownBy(() -> new TopUpRequest(
                subscriberId, new BigDecimal("10.00"), null, "privat-bank:1", "desc"
        )).isInstanceOf(NullPointerException.class);

        assertThatThrownBy(() -> new TopUpRequest(
                subscriberId, new BigDecimal("10.00"), "UAH", null, "desc"
        )).isInstanceOf(NullPointerException.class);

        assertThatThrownBy(() -> new TopUpRequest(
                subscriberId, new BigDecimal("10.00"), "UAH", "privat-bank:1", null
        )).isInstanceOf(NullPointerException.class);
    }

    @Test
    void topUpResult_rejectsNullFields() {
        UUID entryId = UUID.randomUUID();

        assertThatThrownBy(() -> new TopUpResult(
                null, entryId, BigDecimal.TEN, "UAH", BigDecimal.ONE
        )).isInstanceOf(NullPointerException.class);

        assertThatThrownBy(() -> new TopUpResult(
                TopUpStatus.SUCCESS, null, BigDecimal.TEN, "UAH", BigDecimal.ONE
        )).isInstanceOf(NullPointerException.class);

        assertThatThrownBy(() -> new TopUpResult(
                TopUpStatus.SUCCESS, entryId, null, "UAH", BigDecimal.ONE
        )).isInstanceOf(NullPointerException.class);

        assertThatThrownBy(() -> new TopUpResult(
                TopUpStatus.SUCCESS, entryId, BigDecimal.TEN, null, BigDecimal.ONE
        )).isInstanceOf(NullPointerException.class);

        assertThatThrownBy(() -> new TopUpResult(
                TopUpStatus.SUCCESS, entryId, BigDecimal.TEN, "UAH", null
        )).isInstanceOf(NullPointerException.class);
    }
}
