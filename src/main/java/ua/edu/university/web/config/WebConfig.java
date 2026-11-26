package ua.edu.university.web.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                // Фронтенд і бекенд на різних доменах: без цього браузер сховає
                // від JS усі заголовки, крім базових, і «Готові звіти» не
                // побачать ні КП, ні профіль, ні кількість сторінок.
                .exposedHeaders("Content-Disposition", "X-Suitability", "X-Weights-Profile", "X-Report-Pages");
    }
}
