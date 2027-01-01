package xyz.erupt.ai.resume;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import xyz.erupt.ai.config.AiProp;

import java.time.Clock;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies that the default memory backend is unchanged and that the Redis backend is
 * only wired when explicitly opted in, without requiring a running Redis for this test.
 */
public class StreamEventStoreWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(WiringTestConfig.class)
            .withConfiguration(AutoConfigurations.of(StreamEventStoreConfiguration.class));

    @Test
    public void defaultConfigurationUsesInMemoryStore() {
        runner.run(context -> {
            assertNotNull(context.getBean(StreamEventStore.class));
            assertTrue(context.getBeansOfType(InMemoryStreamEventStore.class).size() == 1);
            assertTrue(context.getBeansOfType(RedisStreamEventStore.class).isEmpty());
        });
    }

    @Test
    public void explicitMemoryConfigurationUsesInMemoryStore() {
        runner.withPropertyValues("erupt.ai.stream-store=memory").run(context -> {
            assertTrue(context.getBeansOfType(InMemoryStreamEventStore.class).size() == 1);
            assertTrue(context.getBeansOfType(RedisStreamEventStore.class).isEmpty());
        });
    }

    @Test
    public void redisPropertyWiresRedisStore() {
        runner.withPropertyValues("erupt.ai.stream-store=redis").run(context -> {
            assertNotNull(context.getBean(StreamEventStore.class));
            assertTrue(context.getBeansOfType(StreamEventStore.class).values().stream()
                    .anyMatch(RedisStreamEventStore.class::isInstance));
            assertTrue(context.getBeansOfType(InMemoryStreamEventStore.class).isEmpty());
        });
    }

    @Test
    public void invalidStreamStorePropertyFailsFast() {
        runner.withPropertyValues("erupt.ai.stream-store=unknown").run(context -> {
            assertNotNull(context.getStartupFailure());
            Throwable cause = context.getStartupFailure();
            boolean mentionsKey = false;
            while (cause != null) {
                if (null != cause.getMessage() && cause.getMessage().contains("erupt.ai.stream-store")) {
                    mentionsKey = true;
                    break;
                }
                cause = cause.getCause();
            }
            assertTrue(mentionsKey, "startup failure must name the invalid property");
        });
    }

    @Configuration(proxyBeanMethods = false)
    @org.springframework.boot.context.properties.EnableConfigurationProperties(AiProp.class)
    static class WiringTestConfig {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        StringRedisTemplate stringRedisTemplate() {
            RedisConnection connection = mock(RedisConnection.class);
            when(connection.ping()).thenReturn("PONG");
            RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
            when(factory.getConnection()).thenReturn(connection);
            StringRedisTemplate template = mock(StringRedisTemplate.class);
            when(template.getConnectionFactory()).thenReturn(factory);
            return template;
        }
    }

}
