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

import com.m000gg.plugin.api.spi.webhook.PluginWebhookHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
public class PluginWebhookRegistry {

    private final Map<String, PluginWebhookHandler> handlers = new ConcurrentHashMap<>();

    public void register(String pluginId, PluginWebhookHandler handler) {
        if (pluginId == null || pluginId.isBlank()) {
            throw new IllegalArgumentException("pluginId must not be null or blank");
        }
        Objects.requireNonNull(handler, "handler must not be null");

        if (handlers.putIfAbsent(pluginId, handler) != null) {
            throw new IllegalArgumentException(
                    "Webhook handler is already registered for plugin '" + pluginId + "'");
        }
        log.debug("Registered webhook handler for plugin '{}'", pluginId);
    }

    public void unregister(String pluginId) {
        if (pluginId == null || pluginId.isBlank()) {
            return;
        }
        if (handlers.remove(pluginId) != null) {
            log.debug("Unregistered webhook handler for plugin '{}'", pluginId);
        }
    }

    public Optional<PluginWebhookHandler> find(String pluginId) {
        if (pluginId == null || pluginId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(handlers.get(pluginId));
    }
}
