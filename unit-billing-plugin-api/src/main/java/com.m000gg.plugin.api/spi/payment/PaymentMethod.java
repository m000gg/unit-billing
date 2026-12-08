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

package com.m000gg.plugin.api.spi.payment;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Payment method exposed by a plugin on the administrator top-up page.
 *
 * @param id             unique identifier within the plugin, matching {@code [a-z0-9-]+}
 * @param displayName    button/tab label shown to administrators; supports {@code {{i18n:...}}}
 * @param adminTopUpPath relative path under {@code /admin/plugins/{pluginId}} that renders
 *                       this method's top-up UI (e.g. {@code /topup})
 */
public record PaymentMethod(String id, String displayName, String adminTopUpPath) {

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9-]+");
    private static final int MAX_ID_LENGTH = 64;
    private static final int MAX_PATH_LENGTH = 2000;

    public PaymentMethod {
        id = validateId(id);
        displayName = validateDisplayName(displayName);
        adminTopUpPath = validateRelativePath(adminTopUpPath);
    }

    private static String validateId(String id) {
        Objects.requireNonNull(id, "id");
        if (id.isBlank() || id.length() > MAX_ID_LENGTH || !ID_PATTERN.matcher(id).matches()) {
            throw new IllegalArgumentException(
                    "id must not be blank, must be at most " + MAX_ID_LENGTH
                            + " characters, and must match [a-z0-9-]+");
        }
        return id;
    }

    private static String validateDisplayName(String displayName) {
        Objects.requireNonNull(displayName, "displayName");
        String trimmed = displayName.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("displayName must not be blank");
        }
        return trimmed;
    }

    private static String validateRelativePath(String path) {
        Objects.requireNonNull(path, "adminTopUpPath");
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
                    "adminTopUpPath must start with '/', be at most " + MAX_PATH_LENGTH
                            + " characters, and contain no '..', '\\', '//', '?', '#', or control characters");
        }
        return path;
    }
}
