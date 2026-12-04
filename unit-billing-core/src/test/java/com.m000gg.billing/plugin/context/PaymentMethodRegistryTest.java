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

import com.m000gg.plugin.api.spi.payment.PaymentMethod;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentMethodRegistryTest {

    @Test
    void paymentMethodAcceptsValidInputsAndTrimsDisplayName() {
        PaymentMethod method = new PaymentMethod("cash-desk", "  Cash Desk  ", "/topup/cash");

        assertThat(method.id()).isEqualTo("cash-desk");
        assertThat(method.displayName()).isEqualTo("Cash Desk");
        assertThat(method.adminTopUpPath()).isEqualTo("/topup/cash");
    }

    @Test
    void paymentMethodRejectsNullFields() {
        assertThatNullPointerException().isThrownBy(() -> new PaymentMethod(null, "LiqPay", "/topup"));
        assertThatNullPointerException().isThrownBy(() -> new PaymentMethod("liqpay", null, "/topup"));
        assertThatNullPointerException().isThrownBy(() -> new PaymentMethod("liqpay", "LiqPay", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "LiqPay", "liq_pay", "liq/pay", "liq pay"})
    void paymentMethodRejectsInvalidIds(String id) {
        assertThatIllegalArgumentException().isThrownBy(() -> new PaymentMethod(id, "LiqPay", "/topup"));
    }

    @Test
    void paymentMethodRejectsTooLongIdAndBlankDisplayName() {
        String tooLongId = "a".repeat(65);
        assertThatIllegalArgumentException().isThrownBy(() -> new PaymentMethod(tooLongId, "LiqPay", "/topup"));
        assertThatIllegalArgumentException().isThrownBy(() -> new PaymentMethod("liqpay", "   ", "/topup"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "  ",
            "topup",
            "/../secret",
            "/topup\\cash",
            "/topup//cash",
            "/topup?userId=1",
            "/topup#section",
            "/topup\ncash"
    })
    void paymentMethodRejectsInvalidAdminTopUpPaths(String path) {
        assertThatIllegalArgumentException().isThrownBy(() -> new PaymentMethod("liqpay", "LiqPay", path));
    }

    @Test
    void paymentMethodRejectsTooLongAdminTopUpPath() {
        String tooLongPath = "/" + "a".repeat(2000);
        assertThatIllegalArgumentException().isThrownBy(() -> new PaymentMethod("liqpay", "LiqPay", tooLongPath));
    }

    @Test
    void registersMultipleMethodsPerPluginAndAcrossPlugins() {
        PluginPaymentMethodRegistry registry = new PluginPaymentMethodRegistry();
        PaymentMethod card = new PaymentMethod("liqpay-card", "payment.card", "/card");
        PaymentMethod cash = new PaymentMethod("liqpay-cash", "payment.cash", "/cash");
        PaymentMethod privat = new PaymentMethod("liqpay-card", "payment.privat", "/privat");

        registry.register("liqpay", card);
        registry.register("liqpay", cash);
        registry.register("privat", privat);

        assertThat(registry.getAll()).containsExactly(
                new PluginPaymentMethodRegistry.RegisteredPaymentMethod("liqpay", card),
                new PluginPaymentMethodRegistry.RegisteredPaymentMethod("liqpay", cash),
                new PluginPaymentMethodRegistry.RegisteredPaymentMethod("privat", privat)
        );
    }

    @Test
    void rejectsDuplicateMethodIdWithinSamePluginAndInvalidArguments() {
        PluginPaymentMethodRegistry registry = new PluginPaymentMethodRegistry();
        PaymentMethod first = new PaymentMethod("card", "Card", "/card");
        PaymentMethod duplicate = new PaymentMethod("card", "Card Duplicate", "/card-v2");

        registry.register("liqpay", first);

        assertThatIllegalArgumentException().isThrownBy(() -> registry.register("liqpay", duplicate));
        assertThatIllegalArgumentException().isThrownBy(() -> registry.register(null, first));
        assertThatIllegalArgumentException().isThrownBy(() -> registry.register("  ", first));
        assertThatNullPointerException().isThrownBy(() -> registry.register("liqpay", null));
    }

    @Test
    void unregisterRemovesOnlyTargetPluginAndGetAllReturnsSnapshot() {
        PluginPaymentMethodRegistry registry = new PluginPaymentMethodRegistry();
        PaymentMethod liqpay = new PaymentMethod("liqpay", "LiqPay", "/topup");
        PaymentMethod privat = new PaymentMethod("privat", "Privat24", "/topup");

        registry.register("liqpay-plugin", liqpay);
        registry.register("privat-plugin", privat);

        var snapshotBeforeUnregister = registry.getAll();
        assertThat(snapshotBeforeUnregister).hasSize(2);
        assertThatThrownBy(() -> snapshotBeforeUnregister.clear())
                .isInstanceOf(UnsupportedOperationException.class);

        registry.unregister(null);
        registry.unregister("  ");
        registry.unregister("liqpay-plugin");

        assertThat(registry.getAll()).containsExactly(
                new PluginPaymentMethodRegistry.RegisteredPaymentMethod("privat-plugin", privat)
        );
    }

    @Test
    void contextRegistersMethodWhileActiveAndRejectsWhenDeactivatedOrMissingRegistry() {
        PluginPaymentMethodRegistry registry = new PluginPaymentMethodRegistry();
        DefaultPluginContext context = new DefaultPluginContext(
                "liqpay",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                registry,
                null
        );
        PaymentMethod method = new PaymentMethod("liqpay", "payment.method.liqpay", "/topup");

        context.registerPaymentMethod(method);
        assertThat(registry.getAll()).containsExactly(
                new PluginPaymentMethodRegistry.RegisteredPaymentMethod("liqpay", method)
        );

        assertThatNullPointerException().isThrownBy(() -> context.registerPaymentMethod(null));

        context.deactivate();
        assertThatIllegalStateException().isThrownBy(() ->
                context.registerPaymentMethod(new PaymentMethod("liqpay-2", "Other", "/other")));

        DefaultPluginContext withoutRegistry = new DefaultPluginContext(
                "no-registry",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
        assertThatIllegalStateException().isThrownBy(() -> withoutRegistry.registerPaymentMethod(method));
    }
}
