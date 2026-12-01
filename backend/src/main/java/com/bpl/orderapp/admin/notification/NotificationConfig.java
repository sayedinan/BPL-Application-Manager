package com.bpl.orderapp.admin.notification;

import com.bpl.orderapp.admin.application.ApplicationRepository;
import com.bpl.orderapp.admin.user.UserRepository;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.client.RestClient;

/**
 * Wires the notification module's beans — but only when Gmail
 * credentials are actually configured.
 *
 * <p>Spring Boot auto-configures a {@code JavaMailSender} bean
 * whenever {@code spring.mail.host} is set, regardless of whether
 * username/password are present — {@code spring.mail.host} is
 * always set to {@code smtp.gmail.com} in application.yml, so that
 * bean always exists. It would just fail with an authentication
 * error if actually used with no credentials. This class is what
 * stops it from ever being used in that case: {@link
 * EmailNotificationService} and {@link NotificationRecipientResolver}
 * are only created here, and nothing else in the codebase talks to
 * {@code JavaMailSender} directly.
 *
 * <p>{@code @ConditionalOnProperty} alone isn't quite right here —
 * its default match rule is "matches unless the value equals
 * 'false'", so an empty string (the default set in application.yml,
 * {@code ${MAIL_USERNAME:}}) would still count as present. This
 * uses a SpEL expression instead, which explicitly checks for a
 * non-empty string after the placeholder is resolved.
 *
 * <p>The services are created here with {@code @Bean} methods and are not marked {@code @Component},
 * so that these conditions decide whether they exist. SMS beans are inside this class, so SMS needs the
 * mail setting too.
 */
@Configuration
@ConditionalOnExpression("'${spring.mail.username:}' != ''")
public class NotificationConfig {

    @Bean
    public NotificationRecipientResolver notificationRecipientResolver(UserRepository userRepository) {
        return new NotificationRecipientResolver(userRepository);
    }

    @Bean
    public EmailNotificationService emailNotificationService(
            JavaMailSender mailSender,
            @Value("${spring.mail.username}") String fromAddress,
            NotificationRecipientResolver recipientResolver,
            ApplicationRepository applicationRepository) {
        return new EmailNotificationService(mailSender, fromAddress, recipientResolver, applicationRepository);
    }

    @Bean
    @ConditionalOnExpression("'${durbar.sms.user-id:}' != ''")
    public DurbarSmsClient durbarSmsClient(
            @Value("${durbar.sms.base-url}") String baseUrl,
            @Value("${durbar.sms.user-id}") String userId,
            @Value("${durbar.sms.password}") String password) {
        // The defaults wait for ever, and a hung provider would tie up async threads.
        SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(java.time.Duration.ofSeconds(5));
        requests.setReadTimeout(java.time.Duration.ofSeconds(10));
        RestClient restClient =
                RestClient.builder().baseUrl(baseUrl).requestFactory(requests).build();
        return new DurbarSmsClient(restClient, userId, password);
    }

    @Bean
    @ConditionalOnExpression("'${durbar.sms.user-id:}' != ''")
    public SmsNotificationService smsNotificationService(
            DurbarSmsClient durbarSmsClient,
            SmsSendLogRepository smsSendLogRepository,
            NotificationRecipientResolver recipientResolver,
            Optional<EmailNotificationService> emailNotificationService,
            ApplicationRepository applicationRepository) {
        return new SmsNotificationService(
                durbarSmsClient,
                smsSendLogRepository,
                recipientResolver,
                emailNotificationService,
                applicationRepository);
    }
}
