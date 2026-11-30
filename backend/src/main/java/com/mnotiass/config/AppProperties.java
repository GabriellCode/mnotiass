package com.mnotiass.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private String brokerMode = "rabbitmq";
    private Jwt jwt = new Jwt();
    private Retry retry = new Retry();
    private Queue queue = new Queue();
    private Security security = new Security();

    public String getBrokerMode() {
        return brokerMode;
    }

    public void setBrokerMode(String brokerMode) {
        this.brokerMode = brokerMode;
    }

    public Jwt getJwt() {
        return jwt;
    }

    public void setJwt(Jwt jwt) {
        this.jwt = jwt;
    }

    public Retry getRetry() {
        return retry;
    }

    public void setRetry(Retry retry) {
        this.retry = retry;
    }

    public Queue getQueue() {
        return queue;
    }

    public void setQueue(Queue queue) {
        this.queue = queue;
    }

    public Security getSecurity() {
        return security;
    }

    public void setSecurity(Security security) {
        this.security = security;
    }

    public static class Jwt {
        private String secret;
        private long expirationMs = 86400000L;

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public long getExpirationMs() {
            return expirationMs;
        }

        public void setExpirationMs(long expirationMs) {
            this.expirationMs = expirationMs;
        }
    }

    public static class Retry {
        private int maxAttempts = 3;
        private long initialDelayMs = 1000L;
        private double backoffMultiplier = 2.0;
        private long maxDelayMs = 15000L;

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public long getInitialDelayMs() {
            return initialDelayMs;
        }

        public void setInitialDelayMs(long initialDelayMs) {
            this.initialDelayMs = initialDelayMs;
        }

        public double getBackoffMultiplier() {
            return backoffMultiplier;
        }

        public void setBackoffMultiplier(double backoffMultiplier) {
            this.backoffMultiplier = backoffMultiplier;
        }

        public long getMaxDelayMs() {
            return maxDelayMs;
        }

        public void setMaxDelayMs(long maxDelayMs) {
            this.maxDelayMs = maxDelayMs;
        }
    }

    public static class Queue {
        private String exchange = "notifications.exchange";
        private String mainQueue = "notifications.queue";
        private String mainRoutingKey = "notifications.send";
        private String retryExchange = "notifications.retry.exchange";
        private String retryQueue = "notifications.retry.queue";
        private String retryRoutingKey = "notifications.retry";
        private String dlqExchange = "notifications.dlq.exchange";
        private String dlqQueue = "notifications.dlq";
        private String dlqRoutingKey = "notifications.dead";
        private int inMemoryCapacity = 100000;
        private int inMemoryWorkers = 16;

        public String getExchange() {
            return exchange;
        }

        public void setExchange(String exchange) {
            this.exchange = exchange;
        }

        public String getMainQueue() {
            return mainQueue;
        }

        public void setMainQueue(String mainQueue) {
            this.mainQueue = mainQueue;
        }

        public String getMainRoutingKey() {
            return mainRoutingKey;
        }

        public void setMainRoutingKey(String mainRoutingKey) {
            this.mainRoutingKey = mainRoutingKey;
        }

        public String getRetryExchange() {
            return retryExchange;
        }

        public void setRetryExchange(String retryExchange) {
            this.retryExchange = retryExchange;
        }

        public String getRetryQueue() {
            return retryQueue;
        }

        public void setRetryQueue(String retryQueue) {
            this.retryQueue = retryQueue;
        }

        public String getRetryRoutingKey() {
            return retryRoutingKey;
        }

        public void setRetryRoutingKey(String retryRoutingKey) {
            this.retryRoutingKey = retryRoutingKey;
        }

        public String getDlqExchange() {
            return dlqExchange;
        }

        public void setDlqExchange(String dlqExchange) {
            this.dlqExchange = dlqExchange;
        }

        public String getDlqQueue() {
            return dlqQueue;
        }

        public void setDlqQueue(String dlqQueue) {
            this.dlqQueue = dlqQueue;
        }

        public String getDlqRoutingKey() {
            return dlqRoutingKey;
        }

        public void setDlqRoutingKey(String dlqRoutingKey) {
            this.dlqRoutingKey = dlqRoutingKey;
        }

        public int getInMemoryCapacity() {
            return inMemoryCapacity;
        }

        public void setInMemoryCapacity(int inMemoryCapacity) {
            this.inMemoryCapacity = inMemoryCapacity;
        }

        public int getInMemoryWorkers() {
            return inMemoryWorkers;
        }

        public void setInMemoryWorkers(int inMemoryWorkers) {
            this.inMemoryWorkers = inMemoryWorkers;
        }
    }

    public static class Security {
        private List<String> corsAllowedOrigins = List.of("http://localhost:3000");
        private RateLimit rateLimit = new RateLimit();

        public List<String> getCorsAllowedOrigins() {
            return corsAllowedOrigins;
        }

        public void setCorsAllowedOrigins(List<String> corsAllowedOrigins) {
            this.corsAllowedOrigins = corsAllowedOrigins;
        }

        public RateLimit getRateLimit() {
            return rateLimit;
        }

        public void setRateLimit(RateLimit rateLimit) {
            this.rateLimit = rateLimit;
        }

        public static class RateLimit {
            private boolean enabled = true;
            private int requestsPerMinute = 120;
            private int burstCapacity = 60;
            private int authRequestsPerMinute = 20;
            private int maxPayloadBytes = 65536;
            private boolean trustClientSimHeader = false;

            public boolean isEnabled() {
                return enabled;
            }

            public void setEnabled(boolean enabled) {
                this.enabled = enabled;
            }

            public int getRequestsPerMinute() {
                return requestsPerMinute;
            }

            public void setRequestsPerMinute(int requestsPerMinute) {
                this.requestsPerMinute = requestsPerMinute;
            }

            public int getBurstCapacity() {
                return burstCapacity;
            }

            public void setBurstCapacity(int burstCapacity) {
                this.burstCapacity = burstCapacity;
            }

            public int getAuthRequestsPerMinute() {
                return authRequestsPerMinute;
            }

            public void setAuthRequestsPerMinute(int authRequestsPerMinute) {
                this.authRequestsPerMinute = authRequestsPerMinute;
            }

            public int getMaxPayloadBytes() {
                return maxPayloadBytes;
            }

            public void setMaxPayloadBytes(int maxPayloadBytes) {
                this.maxPayloadBytes = maxPayloadBytes;
            }

            public boolean isTrustClientSimHeader() {
                return trustClientSimHeader;
            }

            public void setTrustClientSimHeader(boolean trustClientSimHeader) {
                this.trustClientSimHeader = trustClientSimHeader;
            }
        }
    }
}
