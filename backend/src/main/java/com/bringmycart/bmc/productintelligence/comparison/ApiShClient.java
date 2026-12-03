package com.bringmycart.bmc.productintelligence.comparison;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import com.bringmycart.bmc.retailer.Retailer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

public class ApiShClient {
    private static final int MAX_RESPONSE_BYTES = 1_000_000;
    private final RestClient client;
    private final ApiShProperties properties;
    private final ApiShCreditBudget creditBudget;
    private final ObjectMapper objectMapper;
    private final java.util.concurrent.Semaphore permits;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ApiShClient.class);

    public ApiShClient(RestClient client, ApiShProperties properties, ApiShCreditBudget creditBudget,
                       ObjectMapper objectMapper) {
        this.client = client;
        this.properties = properties;
        this.creditBudget = creditBudget;
        this.objectMapper = objectMapper;
        this.permits = new java.util.concurrent.Semaphore(Math.max(1, properties.getMaxConcurrentRequests()), true);
    }

    public boolean configured() { return properties.getApiKey() != null && !properties.getApiKey().isBlank(); }

    public JsonNode search(Retailer retailer, String query) {
        return search(retailer, query, Instant.now().plus(properties.getRetailerTimeout()));
    }

    JsonNode search(Retailer retailer, String query, Instant deadline) {
        return get(path(properties.getSearchPaths(), retailer), Map.of("q", query), 1, deadline);
    }

    public JsonNode product(Retailer retailer, Map<String, String> parameters) {
        return product(retailer, parameters, Instant.now().plus(properties.getRetailerTimeout()));
    }

    JsonNode product(Retailer retailer, Map<String, String> parameters, Instant deadline) {
        return get(path(properties.getProductPaths(), retailer), parameters,
            retailer == Retailer.AMAZON ? 3 : 1, deadline);
    }

    private JsonNode get(String path, Map<String, String> parameters, int cost, Instant deadline) {
        if (!configured()) throw new ApiShCallException(ApiShCallException.Kind.NOT_CONFIGURED, 0);
        long started = System.nanoTime();
        Duration remaining = Duration.between(Instant.now(), deadline);
        Duration acquisitionBudget = remaining.minus(properties.getReadTimeout());
        if (acquisitionBudget.isNegative() || acquisitionBudget.isZero()) {
            logFailure(path, "deadline_before_permit", ApiShCallException.Kind.TIMEOUT, 0, started, null);
            throw new ApiShCallException(ApiShCallException.Kind.TIMEOUT, 0);
        }
        long waitMillis = Math.min(properties.getPermitWait().toMillis(), acquisitionBudget.toMillis());
        boolean acquired;
        try {
            acquired = permits.tryAcquire(Math.max(1, waitMillis), java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logFailure(path, "permit_wait", ApiShCallException.Kind.TIMEOUT, 0, started, e);
            throw new ApiShCallException(ApiShCallException.Kind.TIMEOUT, e);
        }
        if (!acquired) {
            logFailure(path, "permit_wait", ApiShCallException.Kind.TIMEOUT, 0, started, null);
            throw new ApiShCallException(ApiShCallException.Kind.TIMEOUT, 0);
        }
        try {
            if (Duration.between(Instant.now(), deadline).compareTo(properties.getReadTimeout()) < 0) {
                logFailure(path, "deadline_after_permit", ApiShCallException.Kind.TIMEOUT, 0, started, null);
                throw new ApiShCallException(ApiShCallException.Kind.TIMEOUT, 0);
            }
            if (!creditBudget.reserve(cost)) throw new ApiShCallException(ApiShCallException.Kind.APPLICATION_BUDGET_EXHAUSTED, 402);
            log.info("API.SH request path={} creditsReserved={}", path, cost);
            return client.get().uri(builder -> {
                var uri = builder.path(path);
                Map<String, Object> uriVariables = new java.util.LinkedHashMap<>();
                int index = 0;
                for (var parameter : parameters.entrySet()) {
                    String variable = "apiShParameter" + index++;
                    uri.queryParam(parameter.getKey(), "{" + variable + "}");
                    uriVariables.put(variable, parameter.getValue());
                }
                return uri.build(uriVariables);
            }).header("x-api-key", properties.getApiKey()).exchange((request, response) -> {
                HttpStatusCode status = response.getStatusCode();
                log.info("API.SH response path={} status={} durationMs={}", path, status.value(), java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                byte[] body;
                try {
                    body = response.getBody().readNBytes(MAX_RESPONSE_BYTES + 1);
                } catch (IOException e) {
                    ApiShCallException.Kind kind = failureKind(e);
                    preserveInterruption(e);
                    logFailure(path, "response_body", kind, status.value(), started, e);
                    throw new ApiShCallException(kind, status.value(), e);
                }
                if (!status.is2xxSuccessful()) throw exceptionFor(status.value());
                if (body.length > MAX_RESPONSE_BYTES) {
                    log.warn("API.SH parse path={} reason=response_size_limit", path);
                    throw new ApiShCallException(ApiShCallException.Kind.INVALID_RESPONSE, status.value());
                }
                try {
                    JsonNode json = objectMapper.readTree(body);
                    if (json == null || !json.isObject())
                        throw new ApiShCallException(ApiShCallException.Kind.INVALID_RESPONSE, status.value());
                    if (json.hasNonNull("error") || json.path("success").isBoolean() && !json.path("success").booleanValue()) {
                        log.warn("API.SH parse path={} reason=provider_error_envelope status={}", path, status.value());
                        throw new ApiShCallException(ApiShCallException.Kind.REMOTE_FAILURE, status.value());
                    }
                    return json;
                } catch (JsonProcessingException e) {
                    logFailure(path, "json_parse", ApiShCallException.Kind.INVALID_RESPONSE, status.value(), started, e);
                    throw new ApiShCallException(ApiShCallException.Kind.INVALID_RESPONSE, status.value(), e);
                }
            });
        } catch (ApiShCallException e) {
            if (e.getCause() == null) logFailure(path, "provider", e.kind(), e.status(), started, null);
            throw e;
        } catch (ResourceAccessException e) {
            ApiShCallException.Kind kind = failureKind(e);
            preserveInterruption(e);
            logFailure(path, "transport", kind, 0, started, e);
            throw new ApiShCallException(kind, e);
        } catch (RuntimeException e) {
            preserveInterruption(e);
            logFailure(path, "request_processing", ApiShCallException.Kind.REMOTE_FAILURE, 0, started, e);
            throw new ApiShCallException(ApiShCallException.Kind.REMOTE_FAILURE, e);
        } finally {
            permits.release();
        }
    }

    private String path(Map<String, String> paths, Retailer retailer) {
        String path = paths.getOrDefault(retailer.name(), paths.get(retailer.name().toLowerCase(java.util.Locale.ROOT)));
        if (path == null || !path.startsWith("/") || path.startsWith("//") || path.contains(".."))
            throw new ApiShCallException(ApiShCallException.Kind.NOT_CONFIGURED, 0);
        return path;
    }

    private ApiShCallException exceptionFor(int status) {
        var kind = switch (status) {
            case 401 -> ApiShCallException.Kind.AUTHENTICATION;
            case 402 -> ApiShCallException.Kind.PROVIDER_BUDGET_EXHAUSTED;
            case 403 -> ApiShCallException.Kind.FORBIDDEN;
            case 404 -> ApiShCallException.Kind.NOT_FOUND;
            case 429 -> ApiShCallException.Kind.RATE_LIMITED;
            default -> ApiShCallException.Kind.REMOTE_FAILURE;
        };
        return new ApiShCallException(kind, status);
    }

    private boolean hasCause(Throwable error, Class<? extends Throwable> type) {
        for (Throwable current = error; current != null; current = current.getCause()) if (type.isInstance(current)) return true;
        return false;
    }

    private ApiShCallException.Kind failureKind(Throwable error) {
        return hasCause(error, java.net.SocketTimeoutException.class)
            || hasCause(error, java.net.http.HttpTimeoutException.class)
            || hasCause(error, InterruptedException.class)
            || hasCause(error, java.io.InterruptedIOException.class)
            ? ApiShCallException.Kind.TIMEOUT : ApiShCallException.Kind.REMOTE_FAILURE;
    }

    private void preserveInterruption(Throwable error) {
        // SocketTimeoutException is an InterruptedIOException but does not mean the calling thread was interrupted.
        // Preserve the flag only for a real interruption (or an already-interrupted thread).
        if (hasCause(error, InterruptedException.class) || Thread.currentThread().isInterrupted())
            Thread.currentThread().interrupt();
    }

    private void logFailure(String path, String stage, ApiShCallException.Kind kind, int status,
                            long started, Throwable error) {
        Throwable root = error;
        while (root != null && root.getCause() != null) root = root.getCause();
        String message = root == null || root.getMessage() == null ? "none" : root.getMessage()
            .replaceAll("https?://\\S+", "[url]").replaceAll("[\\r\\n\\t]+", " ").strip();
        if (configured()) message = message.replace(properties.getApiKey(), "[redacted]");
        if (message.length() > 120) message = message.substring(0, 120);
        log.warn("API.SH failure path={} stage={} category={} status={} durationMs={} exceptionType={} rootCauseType={} message={}",
            path, stage, kind, status, java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started),
            error == null ? "none" : error.getClass().getSimpleName(),
            root == null ? "none" : root.getClass().getSimpleName(), message);
    }
}
