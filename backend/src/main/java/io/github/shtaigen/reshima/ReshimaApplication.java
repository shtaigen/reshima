package io.github.shtaigen.reshima;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ReshimaApplication {

    public static void main(String[] args) {
        SpringApplication.run(ReshimaApplication.class, args);
    }
}
