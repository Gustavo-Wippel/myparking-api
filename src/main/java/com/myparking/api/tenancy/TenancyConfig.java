package com.myparking.api.tenancy;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Liga o {@link TenancySettings} ({@code myparking.tenancy.*}) e o valida na subida. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TenancySettings.class)
class TenancyConfig {
}
