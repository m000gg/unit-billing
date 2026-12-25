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

package com.m000gg.plugin.api.spi.webhook;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;

/**
 * HTTP response returned by a plugin webhook handler.
 *
 * @param statusCode  HTTP status code ({@code 100..599})
 * @param contentType response {@code Content-Type} header value; defaults to {@value #DEFAULT_CONTENT_TYPE}
 * @param body        raw response body bytes
 */
public record PluginWebhookResponse(int statusCode, String contentType, byte[] body) {

    public static final String DEFAULT_CONTENT_TYPE = "text/plain; charset=UTF-8";

    public PluginWebhookResponse {
        if (statusCode < 100 || statusCode > 599) {
            throw new IllegalArgumentException("statusCode must be between 100 and 599");
        }
        contentType = validateContentType(contentType);
        body = body == null ? new byte[0] : body.clone();
    }

    public static PluginWebhookResponse ok() {
        return status(200);
    }

    public static PluginWebhookResponse ok(String body) {
        return status(200, body);
    }

    public static PluginWebhookResponse badRequest(String message) {
        return status(400, message);
    }

    public static PluginWebhookResponse forbidden() {
        return status(403);
    }

    public static PluginWebhookResponse forbidden(String message) {
        return status(403, message);
    }

    public static PluginWebhookResponse status(int statusCode) {
        return new PluginWebhookResponse(statusCode, DEFAULT_CONTENT_TYPE, new byte[0]);
    }

    public static PluginWebhookResponse status(int statusCode, String body) {
        return status(statusCode, DEFAULT_CONTENT_TYPE, body);
    }

    public static PluginWebhookResponse status(int statusCode, String contentType, String body) {
        byte[] bytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        return new PluginWebhookResponse(statusCode, contentType, bytes);
    }

    private static String validateContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return DEFAULT_CONTENT_TYPE;
        }
        String trimmed = contentType.trim();
        if (trimmed.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("contentType must not contain control characters");
        }
        return trimmed;
    }

    @Override
    public byte[] body() {
        return body.clone();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PluginWebhookResponse other)) {
            return false;
        }
        return statusCode == other.statusCode
                && Objects.equals(contentType, other.contentType)
                && Arrays.equals(body, other.body);
    }

    @Override
    public int hashCode() {
        return 31 * Objects.hash(statusCode, contentType) + Arrays.hashCode(body);
    }

    @Override
    public String toString() {
        return "PluginWebhookResponse[statusCode=" + statusCode
                + ", contentType=" + contentType
                + ", bodyLength=" + body.length + "]";
    }
}
