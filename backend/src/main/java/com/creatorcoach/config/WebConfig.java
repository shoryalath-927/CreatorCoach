package com.creatorcoach.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AppProperties props;

    public WebConfig(AppProperties props) {
        this.props = props;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(props.frontendUrl())
                .allowedMethods("GET", "POST", "PATCH", "DELETE", "OPTIONS");
    }

    @Bean
    RestClient instagramRestClient(RestClient.Builder builder) {
        return builder
                .defaultHeader("Accept", "application/json")
                .build();
    }
}
