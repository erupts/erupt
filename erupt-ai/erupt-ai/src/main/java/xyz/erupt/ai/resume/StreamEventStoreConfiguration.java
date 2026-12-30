package xyz.erupt.ai.resume;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import xyz.erupt.ai.config.AiProp;

import java.time.Clock;

/**
 * Conditional wiring for the resumable SSE event cache.
 *
 * <p>Default {@code erupt.ai.stream-store=memory} registers the single-node
 * {@link InMemoryStreamEventStore} and requires no Redis dependency. Explicit
 * {@code erupt.ai.stream-store=redis} registers {@link RedisStreamEventStore} instead
 * and fails fast if Redis or {@code spring-boot-starter-data-redis} is unavailable.
 */
@Configuration(proxyBeanMethods = false)
public class StreamEventStoreConfiguration {

    @Bean
    @ConditionalOnMissingBean(StreamEventStore.class)
    @ConditionalOnProperty(prefix = "erupt.ai", name = "stream-store", havingValue = "memory", matchIfMissing = true)
    public InMemoryStreamEventStore inMemoryStreamEventStore(AiProp aiProp, ObjectProvider<Clock> clock) {
        return new InMemoryStreamEventStore(aiProp, clock.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(StreamEventStore.class)
    @ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
    @ConditionalOnProperty(prefix = "erupt.ai", name = "stream-store", havingValue = "redis")
    public StreamEventStore redisStreamEventStore(AiProp aiProp,
                                                       ObjectProvider<StringRedisTemplate> templates,
                                                       ObjectProvider<Clock> clock) {
        StringRedisTemplate template = templates.getIfAvailable();
        if (null == template) {
            throw new IllegalStateException("erupt.ai.stream-store=redis requires "
                    + "spring-boot-starter-data-redis and a StringRedisTemplate bean");
        }
        return new RedisStreamEventStore(template, aiProp, clock.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(StreamEventStore.class)
    @ConditionalOnMissingClass("org.springframework.data.redis.core.StringRedisTemplate")
    @ConditionalOnProperty(prefix = "erupt.ai", name = "stream-store", havingValue = "redis")
    public StreamEventStore missingRedisDependency() {
        throw new IllegalStateException("erupt.ai.stream-store=redis requires "
                + "spring-boot-starter-data-redis on the application classpath");
    }

}
