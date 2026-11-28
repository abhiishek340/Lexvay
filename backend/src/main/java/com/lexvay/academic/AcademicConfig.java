package com.lexvay.academic;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(AcademicProperties.class)
class AcademicConfig {
}
