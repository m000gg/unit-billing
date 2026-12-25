package com.m000gg.billing.plugin.context;


import com.m000gg.plugin.api.spi.payment.PaymentMethod;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.*;

@Slf4j
@Component
public class PluginPaymentMethodRegistry {
    private final Map<String, List<PaymentMethod>> paymentMethods = new LinkedHashMap<>();

    public synchronized void register(String pluginId, PaymentMethod method) {
        if (pluginId == null || pluginId.isBlank()) {
            throw new IllegalArgumentException("pluginId must not be null or blank");
        }
        Objects.requireNonNull(method, "method must not be null");

        List<PaymentMethod> methods = paymentMethods.computeIfAbsent(pluginId, k -> new ArrayList<>());
        boolean duplicate = methods.stream().anyMatch(existing -> existing.id().equals(method.id()));
        if (duplicate) {
            throw new IllegalArgumentException("Payment method '" + method.id() + "' is already registered for plugin '" + pluginId + "'");
        }
        methods.add(method);
    }

    public synchronized void unregister(String pluginId) {
        if (pluginId == null || pluginId.isBlank()) {
            return;
        }
        if (paymentMethods.remove(pluginId) != null) {
            log.debug("Unregistered payment method for plugin '{}'", pluginId);
        }
    }


    public synchronized List<RegisteredPaymentMethod> getAll() {
        List<RegisteredPaymentMethod> result = new ArrayList<>();
        paymentMethods.forEach((pluginId, methods) ->
                methods.forEach(method -> result.add(new RegisteredPaymentMethod(pluginId, method))));
        return List.copyOf(result);
    }

    public record RegisteredPaymentMethod(String pluginId, PaymentMethod method) {
    }
}
