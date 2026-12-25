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

import com.m000gg.billing.plugin.PluginManager;
import com.m000gg.plugin.api.spi.webhook.PluginWebhookRequest;
import com.m000gg.plugin.api.spi.webhook.PluginWebhookResponse;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

@RestController
@RequiredArgsConstructor
public class PluginWebhookController {
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private final PluginManager pluginManager;

    @RequestMapping(
            value = {
                    "/webhooks/plugins/{pluginId}",
                    "/webhooks/plugins/{pluginId}/**"},
            method = {RequestMethod.POST, RequestMethod.GET})
    public ResponseEntity<byte[]> handleWebhook(@PathVariable String pluginId, HttpServletRequest request) throws IOException {
        String path = extractRelativePath(pluginId, request);
        byte[] body = readBodyWithLimit(request.getInputStream());
        Map<String, List<String>> headers = extractHeaders(request);
        PluginWebhookRequest webhookRequest;
        try {
            Map<String, List<String>> parameters = extractParameters(request, body);
            webhookRequest = new PluginWebhookRequest(
                    request.getMethod(),
                    path,
                    headers,
                    parameters,
                    body
            );
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook request");
        }

        PluginWebhookResponse response = pluginManager.handleWebhook(pluginId, webhookRequest);
        return ResponseEntity.status(response.statusCode())
                .header(HttpHeaders.CONTENT_TYPE, response.contentType())
                .body(response.body());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Void> handleResponseStatus(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).build();
    }


    private static String extractRelativePath(String pluginId, HttpServletRequest request) {
        String baseUri = "/webhooks/plugins/" + pluginId;
        String requestPath =
                request.getRequestURI().substring(request.getContextPath().length());
        if (!requestPath.startsWith(baseUri)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook path");
        }
        String path = requestPath.substring(baseUri.length());
        return path.isEmpty() ? "/" : path;
    }

    private static byte[] readBodyWithLimit(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > MAX_BODY_BYTES) {
                throw new ResponseStatusException(HttpStatusCode.valueOf(413));
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static Map<String, List<String>> extractHeaders(HttpServletRequest request) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        while (names != null && names.hasMoreElements()) {
            String name = names.nextElement();
            headers.put(name, Collections.list(request.getHeaders(name)));
        }
        return headers;
    }

    private static Map<String, List<String>> extractParameters(HttpServletRequest request,
                                                               byte[] body) {
        Map<String, List<String>> params = new LinkedHashMap<>();

        String contentType = request.getContentType();
        boolean isFormUrlEncoded = contentType != null
                && contentType.toLowerCase(Locale.ROOT).startsWith(MediaType.APPLICATION_FORM_URLENCODED_VALUE);

        if (isFormUrlEncoded && body.length > 0) {
            if (request.getQueryString() != null) {
                parseUrlEncoded(request.getQueryString(), params);
            }
            parseUrlEncoded(new String(body, StandardCharsets.UTF_8), params);
            return params;
        }

        request.getParameterMap().forEach((key, values) ->
                params.put(key, new ArrayList<>(Arrays.asList(values))));
        return params;
    }

    private static void parseUrlEncoded(String formBody, Map<String, List<String>> target) {
        for (String pair : formBody.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int idx = pair.indexOf('=');
            String rawKey = idx >= 0 ? pair.substring(0, idx) : pair;
            String rawValue = idx >= 0 ? pair.substring(idx + 1) : "";
            String key = URLDecoder.decode(rawKey, StandardCharsets.UTF_8);
            String value = URLDecoder.decode(rawValue, StandardCharsets.UTF_8);
            target.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
        }
    }



}
