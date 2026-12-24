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
import java.util.*;

/**
 * Unauthenticated HTTP webhook request delivered to a plugin.
 *
 * @param method     normalized HTTP method, for example {@code POST} or {@code GET}
 * @param path       relative path inside the plugin webhook namespace starting with {@code '/'}
 * @param headers    immutable request headers keyed in lowercase
 * @param parameters immutable query and form parameters
 * @param body       raw request body bytes
 */
public record PluginWebhookRequest(String method, String path, Map<String,
        List<String>> headers, Map<String, List<String>> parameters, byte[] body) {


    private static final int MAX_PATH_LENGTH = 2000;

    public PluginWebhookRequest {
        method = validateMethod(method);
        path = validatePath(path);
        headers = copyMultiMap(headers, "headers", true);
        parameters = copyMultiMap(parameters, "parameters", false);
        body = body == null ? new byte[0] : body.clone();
    }


    private static String validateMethod(String method) {
        Objects.requireNonNull(method, "method");
        String normalized = method.trim().toUpperCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("method must not be blank");
        }
        return normalized;
    }

    private static String validatePath(String path) {
        Objects.requireNonNull(path, "path");
        boolean valid = !path.isEmpty()
                && path.length() <= MAX_PATH_LENGTH
                && path.charAt(0) == '/'
                && !path.contains("..")
                && !path.contains("\\")
                && !path.contains("//")
                && !path.contains("?")
                && !path.contains("#")
                && path.chars().noneMatch(Character::isISOControl);
        if (!valid) {
            throw new IllegalArgumentException(
                    "path must start with '/', be at most " + MAX_PATH_LENGTH
                            + " characters, and contain no '..', '\\', '//', '?', '#', or control characters");
        }
        return path;
    }


    private static Map<String, List<String>> copyMultiMap(Map<String, List<String>> source, String name, boolean lowercaseKeys) {
        Objects.requireNonNull(source, name);
        Map<String, List<String>> copy = new LinkedHashMap<>();
        source.forEach((key, values) -> {
            Objects.requireNonNull(key, name + " key must not be null");
            Objects.requireNonNull(values, name + " values must not be null");
            String normalizedKey = lowercaseKeys ? key.toLowerCase(Locale.ROOT) : key;
            List<String> immutableValues = List.copyOf(values);
            copy.merge(normalizedKey, immutableValues, (existing, added) -> {
                List<String> merged = new ArrayList<>(existing.size() + added.size());
                merged.addAll(existing);
                merged.addAll(added);
                return List.copyOf(merged);
            });
        });
        return Collections.unmodifiableMap(copy);
    }


    @Override
    public byte[] body() {
        return body.clone();
    }

    /** @return the raw request body decoded as UTF-8 */
    public String bodyAsString() {
        return new String(body, StandardCharsets.UTF_8);
    }

    /** @return the first value of the query or form parameter, if present */
    public Optional<String> parameter(String name) {
        return firstValue(parameters, name);
    }

    /** @return the first value of the HTTP header matched case-insensitively, if present */
    public Optional<String> header(String name) {
        if (name == null) {
            return Optional.empty();
        }
        return firstValue(headers, name.toLowerCase(Locale.ROOT));
    }

    private static Optional<String> firstValue(Map<String, List<String>> map, String key) {
        if (key == null) {
            return Optional.empty();
        }
        List<String> values = map.get(key);
        return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.get(0));
    }


    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PluginWebhookRequest other)) {
            return false;
        }
        return Objects.equals(method, other.method)
                && Objects.equals(path, other.path)
                && Objects.equals(headers, other.headers)
                && Objects.equals(parameters, other.parameters)
                && Arrays.equals(body, other.body);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(method, path, headers, parameters);
        return 31 * result + Arrays.hashCode(body);
    }

    @Override
    public String toString() {
        return "PluginWebhookRequest[method=" + method
                + ", path=" + path
                + ", headers=" + headers.keySet()
                + ", parameters=" + parameters.keySet()
                + ", bodyLength=" + body.length + "]";
    }


}
