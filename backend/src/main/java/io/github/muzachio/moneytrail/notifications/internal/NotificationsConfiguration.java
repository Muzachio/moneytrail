package io.github.muzachio.moneytrail.notifications.internal;

import java.time.InstantSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PushProperties.class)
class NotificationsConfiguration {

    /** Where sending is on, keys that are missing or wrong stop the app from starting. */
    @Bean
    ApplicationKeys applicationKeys(PushProperties push) {
        return push.enabled() ? ApplicationKeys.parse(push.keys()) : ApplicationKeys.generate();
    }

    @Bean
    PushSender pushSender(PushProperties push, ApplicationKeys keys, JsonMapper json) {
        if (!push.enabled()) {
            return new LoggingPushSender();
        }
        return new WebPushSender(new ApplicationTokens(keys, push.contact(), json, InstantSource.system()), json);
    }
}
