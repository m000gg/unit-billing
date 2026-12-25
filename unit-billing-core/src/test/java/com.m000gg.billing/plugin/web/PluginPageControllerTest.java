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

package com.m000gg.billing.plugin.web;

import com.m000gg.billing.identity.AdminRepository;
import com.m000gg.billing.plugin.PluginArea;
import com.m000gg.billing.plugin.PluginManager;
import com.m000gg.billing.subscribers.ApplicationUser;
import com.m000gg.billing.subscribers.ApplicationUserRepository;
import com.m000gg.plugin.api.ui.PluginPageRequest;
import com.m000gg.plugin.api.ui.PluginPageResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.ui.ConcurrentModel;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Proxy;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PluginPageControllerTest {

    @Test
    void rejectsSoftDeletedSubscriberBeforeCallingPlugin() {
        ApplicationUser deletedUser = new ApplicationUser();
        deletedUser.setId(UUID.randomUUID());
        deletedUser.setEmail("deleted@example.com");
        deletedUser.setDeleted(true);

        AtomicBoolean pluginCalled = new AtomicBoolean(false);
        PluginPageController controller = controllerWith(Optional.of(deletedUser), pluginCalled, new AtomicReference<>());

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/client/plugins/service-subscription/subscribe");
        TestingAuthenticationToken auth = new TestingAuthenticationToken("deleted@example.com", "pw", "ROLE_USER");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                controller.handlePluginPage("service-subscription", request, auth, Locale.ENGLISH, new ConcurrentModel()));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        assertFalse(pluginCalled.get(), "Plugin must not be invoked for soft-deleted subscribers");
    }

    @Test
    void rejectsMissingSubscriberBeforeCallingPlugin() {
        AtomicBoolean pluginCalled = new AtomicBoolean(false);
        PluginPageController controller = controllerWith(Optional.empty(), pluginCalled, new AtomicReference<>());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/client/plugins/service-subscription");
        TestingAuthenticationToken auth = new TestingAuthenticationToken("missing@example.com", "pw", "ROLE_USER");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                controller.handlePluginPage("service-subscription", request, auth, Locale.ENGLISH, new ConcurrentModel()));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        assertFalse(pluginCalled.get());
    }

    @Test
    void forwardsActiveSubscriberIdToPlugin() {
        UUID activeId = UUID.randomUUID();
        ApplicationUser activeUser = new ApplicationUser();
        activeUser.setId(activeId);
        activeUser.setEmail("active@example.com");
        activeUser.setDeleted(false);

        AtomicBoolean pluginCalled = new AtomicBoolean(false);
        AtomicReference<PluginPageRequest> capturedRequest = new AtomicReference<>();
        PluginPageController controller = controllerWith(Optional.of(activeUser), pluginCalled, capturedRequest);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/client/plugins/service-subscription");
        request.setAttribute(CsrfToken.class.getName(), new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "test-token"));
        TestingAuthenticationToken auth = new TestingAuthenticationToken("active@example.com", "pw", "ROLE_USER");

        String view = controller.handlePluginPage("service-subscription", request, auth, Locale.ENGLISH, new ConcurrentModel());

        assertEquals("layout/client-plugin-layout", view);
        assertTrue(pluginCalled.get());
        assertEquals(activeId, capturedRequest.get().userId());
    }

    private static PluginPageController controllerWith(
            Optional<ApplicationUser> userResult,
            AtomicBoolean pluginCalled,
            AtomicReference<PluginPageRequest> capturedRequest
    ) {
        PluginManager stubManager = new PluginManager(null, null, null, null, null, null, null, null, null, null) {
            @Override
            public PluginPageResponse renderPage(String pluginId, PluginArea area, PluginPageRequest request) {
                pluginCalled.set(true);
                capturedRequest.set(request);
                return PluginPageResponse.html("Subscriptions", "<p>ok</p>");
            }
        };

        ApplicationUserRepository userRepo = (ApplicationUserRepository) Proxy.newProxyInstance(
                ApplicationUserRepository.class.getClassLoader(),
                new Class<?>[]{ApplicationUserRepository.class},
                (proxy, method, args) -> {
                    if ("findByEmail".equals(method.getName())) {
                        return userResult;
                    }
                    throw new UnsupportedOperationException(method.getName());
                }
        );

        AdminRepository adminRepo = (AdminRepository) Proxy.newProxyInstance(
                AdminRepository.class.getClassLoader(),
                new Class<?>[]{AdminRepository.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException(method.getName());
                }
        );

        return new PluginPageController(stubManager, userRepo, adminRepo);
    }
}
