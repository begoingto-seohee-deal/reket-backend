package com.goingon.reketbackend.domain.user.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(LoginProperties.class)
public class LoginConfig {
}
