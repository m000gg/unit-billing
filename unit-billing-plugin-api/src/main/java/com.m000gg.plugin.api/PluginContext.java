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

package com.m000gg.plugin.api;

import com.m000gg.plugin.api.command.balance.BalanceCharger;
import com.m000gg.plugin.api.command.balance.BalanceTopUp;
import com.m000gg.plugin.api.db.PluginDatabase;
import com.m000gg.plugin.api.event.BalanceChanged;
import com.m000gg.plugin.api.query.fx.ExchangeRateDirectory;
import com.m000gg.plugin.api.query.settings.PluginSettings;
import com.m000gg.plugin.api.query.user.UserDirectory;
import com.m000gg.plugin.api.spi.fx.ExchangeRateProvider;
import com.m000gg.plugin.api.spi.payment.PaymentMethod;
import com.m000gg.plugin.api.spi.webhook.PluginWebhookHandler;
import com.m000gg.plugin.api.spi.webhook.PluginWebhookResponse;
import com.m000gg.plugin.api.ui.PluginUi;

import java.util.function.Consumer;

public interface PluginContext {
    /**
     * Registers an asynchronous listener that receives immutable snapshots of
     * committed balance changes. Events are delivered in order for each plugin,
     * and listener failures do not affect the completed transaction or other
     * plugins. Callbacks must not be used for synchronous financial decisions.
     */
    void onBalanceChanged(Consumer<BalanceChanged> handler);

    UserDirectory users();

    PluginSettings settings();

    ExchangeRateDirectory exchangeRates();

    /**
     * Registers an exchange rate provider supplied by this plugin.
     * The registration is automatically removed when the plugin is stopped.
     */
    void registerExchangeRateProvider(ExchangeRateProvider provider);

    BalanceCharger balanceCharger();

    PluginUi ui();

    PluginDatabase database();

    BalanceTopUp balanceTopUp();

    /**
     * Registers a payment method supplied by this plugin.
     */
    void registerPaymentMethod(PaymentMethod method);

    /**
     * Registers a webhook handler supplied by this plugin.
     */
    void registerWebhookHandler(PluginWebhookHandler handler);
}
