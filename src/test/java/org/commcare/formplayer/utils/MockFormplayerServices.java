package org.commcare.formplayer.utils;

import org.commcare.formplayer.services.FormDefinitionService;
import org.commcare.formplayer.services.FormSessionService;
import org.commcare.formplayer.services.HqUserDetailsService;
import org.commcare.formplayer.services.MediaMetaDataService;
import org.commcare.formplayer.services.MenuSessionService;
import org.commcare.formplayer.services.VirtualDataInstanceService;
import org.commcare.formplayer.util.NotificationLogger;
import org.commcare.formplayer.web.client.WebClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Replaces the services that {@link TestContext} leaves out with Mockito mocks.
 *
 * <p>Declare it on a test class that loads {@link TestContext}. {@code @MockitoBean} is only
 * detected on test classes, not on configuration classes such as {@link TestContext} itself.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@MockitoBean(types = {
        MediaMetaDataService.class,
        FormSessionService.class,
        FormDefinitionService.class,
        MenuSessionService.class,
        VirtualDataInstanceService.class,
        WebClient.class,
        HqUserDetailsService.class,
        NotificationLogger.class
})
public @interface MockFormplayerServices {
}
