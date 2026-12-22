// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.clickconsumer.store.impl;

import com.nexarank.clickconsumer.model.ClickAggregate;
import com.nexarank.clickconsumer.model.ClickEvent;
import com.nexarank.clickconsumer.store.ClickEventStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.net.URI;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Optional;

@Component
@ConditionalOnProperty(name = "nexarank.store", havingValue = "postgresql")
public class PostgresClickEventStore implements ClickEventStore {

    private static final Logger log = LoggerFactory.getLogger(PostgresClickEventStore.class);

    @Value("${nexarank.api.base-url:http://nexarank-api.default.svc.cluster.local/nexarank/api/v1}")
    private String apiBaseUrl;

    @Value("${nexarank.api.tenant-id:default}")
    private String tenantId;

    @Value("${nexarank.api.project-id:main}")
    private String projectId;

    // Shared secret nexarank-api requires (NR-179) before it trusts the
    // X-Tenant-Id/X-Project-Id headers. Without it every click was rejected 403.
    @Value("${nexarank.api.api-key:}")
    private String apiKey;

    private final ObjectMapper mapper = new ObjectMapper();

    @Override
    public void upsertClickAggregate(ClickAggregate aggregate) {
        try {
            Map<String, Object> click = new LinkedHashMap<>();
            String sessionId = aggregate.getSessionId();
            click.put("sessionId", sessionId != null && !sessionId.isBlank() ? sessionId : "anonymous");
            click.put("query", aggregate.getQuery());
            click.put("productId", aggregate.getProductId() != null ? aggregate.getProductId() : "");
            click.put("productTitle", aggregate.getProductTitle() != null ? aggregate.getProductTitle() : "");
            click.put("position", (int) aggregate.getAvgPosition());
            if (aggregate.getVariantId() != null) click.put("variantId", aggregate.getVariantId());

            int status = post("/clicks", mapper.writeValueAsString(click));
            if (status != 201) {
                log.warn("Failed to store click event: HTTP {}", status);
            }

            // If this click was part of an A/B test, notify nexarank-api
            // variantId format: "{abTestId}:{variant}" e.g. "abc-123:A"
            if (aggregate.getVariantId() != null && aggregate.getVariantId().contains(":")) {
                String[] parts = aggregate.getVariantId().split(":", 2);
                int abStatus = post("/ab-tests/" + parts[0] + "/click",
                        mapper.writeValueAsString(Map.of("variant", parts[1])));
                if (abStatus >= 300) {
                    log.warn("Failed to record A/B click for test {}: HTTP {}", parts[0], abStatus);
                }
            }

        } catch (Exception e) {
            log.error("Failed to store click event via API: {}", e.getMessage());
        }
    }

    // HttpURLConnection, not java.net.http.HttpClient (Java 25 AArch64 SSL bug).
    private int post(String path, String json) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) URI.create(apiBaseUrl + path).toURL().openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(5000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("X-Tenant-Id", tenantId);
            conn.setRequestProperty("X-Project-Id", projectId);
            if (apiKey != null && !apiKey.isBlank()) conn.setRequestProperty("X-Api-Key", apiKey);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(json.getBytes(StandardCharsets.UTF_8));
            }
            return conn.getResponseCode();
        } finally {
            conn.disconnect();
        }
    }

    @Override
    public Optional<ClickAggregate> findByQueryAndProductId(String query, String productId) {
        return Optional.empty();
    }

    @Override
    public List<ClickAggregate> findLowCtrQueries(int minImpressions, double maxCtr, int limit) {
        return List.of();
    }

    @Override
    public List<ClickAggregate> findHighCtrAtLowPosition(double minCtr, double maxAvgPosition, int limit) {
        return List.of();
    }

    @Override
    public List<ClickAggregate> findTopClickedForQuery(String query, int limit) {
        return List.of();
    }
}
