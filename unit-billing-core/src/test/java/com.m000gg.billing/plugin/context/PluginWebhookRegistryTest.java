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
import com.m000gg.plugin.api.spi.webhook.PluginWebhookRequest;
import com.m000gg.plugin.api.spi.webhook.PluginWebhookResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PluginWebhookRegistryTest {

    @Test
    void webhookRequestNormalizesMethodHeadersCopiesCollectionsAndDefendsBodyBytes() {
        Map<String, List<String>> rawHeaders = new LinkedHashMap<>();
        rawHeaders.put("X-Signature", new ArrayList<>(List.of("sig-1")));
        rawHeaders.put("x-signature", new ArrayList<>(List.of("sig-2")));
        Map<String, List<String>> rawParams = new LinkedHashMap<>();
        rawParams.put("data", new ArrayList<>(List.of("payload")));
        byte[] rawBody = "raw-payload".getBytes(StandardCharsets.UTF_8);

        PluginWebhookRequest request = new PluginWebhookRequest(
                " post ",
                "/callback",
                rawHeaders,
                rawParams,
                rawBody
        );

        rawHeaders.clear();
        rawParams.clear();
        rawBody[0] = 'X';

        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/callback");
        assertThat(request.headers()).containsEntry("x-signature", List.of("sig-1", "sig-2"));
        assertThat(request.header("X-SIGNATURE")).contains("sig-1");
        assertThat(request.header(null)).isEmpty();
        assertThat(request.parameter("data")).contains("payload");
        assertThat(request.parameter(null)).isEmpty();
        assertThat(request.bodyAsString()).isEqualTo("raw-payload");

        byte[] readBack = request.body();
        readBack[0] = 'Z';
        assertThat(request.bodyAsString()).isEqualTo("raw-payload");
        assertThat(request.toString()).doesNotContain("raw-payload").contains("bodyLength=11");

        assertThatThrownBy(() -> request.headers().put("a", List.of("b")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> request.parameters().put("a", List.of("b")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> request.headers().get("x-signature").add("sig-3"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void webhookRequestSupportsNullBodyAndValueEquality() {
        PluginWebhookRequest first = new PluginWebhookRequest(
                "POST",
                "/",
                Map.of("Content-Type", List.of("application/json")),
                Map.of(),
                "{\"ok\":true}".getBytes(StandardCharsets.UTF_8)
        );
        PluginWebhookRequest second = new PluginWebhookRequest(
                "post",
                "/",
                Map.of("content-type", List.of("application/json")),
                Map.of(),
                "{\"ok\":true}".getBytes(StandardCharsets.UTF_8)
        );
        PluginWebhookRequest emptyBody = new PluginWebhookRequest("GET", "/", Map.of(), Map.of(), null);

        assertThat(first).isEqualTo(second);
        assertThat(first.hashCode()).isEqualTo(second.hashCode());
        assertThat(emptyBody.body()).isEmpty();
        assertThat(emptyBody.bodyAsString()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "  ",
            "callback",
            "/../secret",
            "/callback\\hook",
            "/callback//hook",
            "/callback?a=1",
            "/callback#frag",
            "/callback\nhook"
    })
    void webhookRequestRejectsInvalidPaths(String path) {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new PluginWebhookRequest("POST", path, Map.of(), Map.of(), new byte[0]));
    }

    @Test
    void webhookRequestRejectsInvalidMethodTooLongPathAndNullArguments() {
        assertThatNullPointerException().isThrownBy(() ->
                new PluginWebhookRequest(null, "/", Map.of(), Map.of(), new byte[0]));
        assertThatNullPointerException().isThrownBy(() ->
                new PluginWebhookRequest("POST", null, Map.of(), Map.of(), new byte[0]));
        assertThatNullPointerException().isThrownBy(() ->
                new PluginWebhookRequest("POST", "/", null, Map.of(), new byte[0]));
        assertThatNullPointerException().isThrownBy(() ->
                new PluginWebhookRequest("POST", "/", Map.of(), null, new byte[0]));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new PluginWebhookRequest("   ", "/", Map.of(), Map.of(), new byte[0]));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new PluginWebhookRequest("POST", "/" + "a".repeat(2000), Map.of(), Map.of(), new byte[0]));
    }

    @Test
    void webhookResponseFactoriesValidateStatusContentTypeAndDefendBodyBytes() {
        PluginWebhookResponse okEmpty = PluginWebhookResponse.ok();
        PluginWebhookResponse okBody = PluginWebhookResponse.ok("ok");
        PluginWebhookResponse bad = PluginWebhookResponse.badRequest("bad payload");
        PluginWebhookResponse forbiddenEmpty = PluginWebhookResponse.forbidden();
        PluginWebhookResponse forbiddenMsg = PluginWebhookResponse.forbidden("bad sig");
        PluginWebhookResponse custom = PluginWebhookResponse.status(202, " application/json ", "{\"accepted\":true}");

        assertThat(okEmpty.statusCode()).isEqualTo(200);
        assertThat(okEmpty.body()).isEmpty();
        assertThat(okEmpty.contentType()).isEqualTo(PluginWebhookResponse.DEFAULT_CONTENT_TYPE);
        assertThat(okBody.body()).isEqualTo("ok".getBytes(StandardCharsets.UTF_8));
        assertThat(bad.statusCode()).isEqualTo(400);
        assertThat(forbiddenEmpty.statusCode()).isEqualTo(403);
        assertThat(forbiddenMsg.statusCode()).isEqualTo(403);
        assertThat(custom.statusCode()).isEqualTo(202);
        assertThat(custom.contentType()).isEqualTo("application/json");

        byte[] source = "hello".getBytes(StandardCharsets.UTF_8);
        PluginWebhookResponse binary = new PluginWebhookResponse(200, " ", source);
        source[0] = 'X';
        assertThat(binary.contentType()).isEqualTo(PluginWebhookResponse.DEFAULT_CONTENT_TYPE);
        assertThat(binary.body()).isEqualTo("hello".getBytes(StandardCharsets.UTF_8));
        byte[] out = binary.body();
        out[0] = 'Y';
        assertThat(binary.body()).isEqualTo("hello".getBytes(StandardCharsets.UTF_8));

        PluginWebhookResponse copy = new PluginWebhookResponse(200, null, "hello".getBytes(StandardCharsets.UTF_8));
        assertThat(binary).isEqualTo(copy);
        assertThat(binary.hashCode()).isEqualTo(copy.hashCode());
        assertThat(binary.toString()).doesNotContain("hello").contains("bodyLength=5");

        assertThatIllegalArgumentException().isThrownBy(() -> PluginWebhookResponse.status(99));
        assertThatIllegalArgumentException().isThrownBy(() -> PluginWebhookResponse.status(600));
        assertThatIllegalArgumentException().isThrownBy(() ->
                PluginWebhookResponse.status(200, "text/plain\r\nX-Injected: 1", "ok"));
    }

    @Test
    void registryRegistersFindsRejectsDuplicatesAndUnregistersSafely() {
        PluginWebhookRegistry registry = new PluginWebhookRegistry();
        PluginWebhookHandler handlerA = req -> PluginWebhookResponse.ok("a");
        PluginWebhookHandler handlerB = req -> PluginWebhookResponse.ok("b");

        registry.register("privat-bank", handlerA);
        registry.register("stripe", handlerB);

        assertThat(registry.find("privat-bank")).contains(handlerA);
        assertThat(registry.find("stripe")).contains(handlerB);
        assertThat(registry.find("unknown")).isEmpty();
        assertThat(registry.find(null)).isEmpty();
        assertThat(registry.find("  ")).isEmpty();

        assertThatIllegalArgumentException().isThrownBy(() -> registry.register("privat-bank", handlerB));
        assertThatIllegalArgumentException().isThrownBy(() -> registry.register(null, handlerA));
        assertThatIllegalArgumentException().isThrownBy(() -> registry.register("  ", handlerA));
        assertThatNullPointerException().isThrownBy(() -> registry.register("other", null));

        registry.unregister(null);
        registry.unregister("  ");
        registry.unregister("privat-bank");

        assertThat(registry.find("privat-bank")).isEmpty();
        assertThat(registry.find("stripe")).contains(handlerB);
    }

    @Test
    void contextRegistersWebhookHandlerWhileActiveAndRejectsAfterDeactivateOrMissingRegistry() {
        PluginWebhookRegistry registry = new PluginWebhookRegistry();
        DefaultPluginContext context = new DefaultPluginContext(
                "privat-bank",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                registry
        );
        PluginWebhookHandler handler = req -> PluginWebhookResponse.ok();

        context.registerWebhookHandler(handler);
        assertThat(registry.find("privat-bank")).contains(handler);
        assertThatNullPointerException().isThrownBy(() -> context.registerWebhookHandler(null));

        context.deactivate();
        assertThatIllegalStateException().isThrownBy(() -> context.registerWebhookHandler(handler));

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
        assertThatIllegalStateException().isThrownBy(() -> withoutRegistry.registerWebhookHandler(handler));
    }
}
