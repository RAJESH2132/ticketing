package com.ticketing.config;

import java.util.List;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Prod only: stops startup before any bean is created when a required secret is missing, and names
 * every missing variable (SPEC 4.1 "fail fast on missing secrets").
 *
 * <p>Needed because Spring Boot leaves an unresolved {@code ${DB_URL}} as literal text when it
 * binds settings, so the real error would appear later and unclearly ("'url' must start with
 * jdbc").
 */
@Component
@Profile("prod")
class RequiredProdSecrets implements BeanFactoryPostProcessor, EnvironmentAware {

  static final List<String> REQUIRED =
      List.of(
          "DB_URL",
          "DB_USERNAME",
          "DB_PASSWORD",
          "JWT_PRIVATE_KEY",
          "JWT_PUBLIC_KEY",
          "GOOGLE_CLIENT_ID",
          "GOOGLE_CLIENT_SECRET",
          "MICROSOFT_CLIENT_ID",
          "MICROSOFT_CLIENT_SECRET");

  private Environment environment;

  @Override
  public void setEnvironment(Environment environment) {
    this.environment = environment;
  }

  @Override
  public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
    List<String> missing =
        REQUIRED.stream()
            .filter(name -> !StringUtils.hasText(environment.getProperty(name)))
            .toList();
    if (!missing.isEmpty()) {
      throw new IllegalStateException(
          "Missing required environment variables for the prod profile: " + missing);
    }
  }
}
