package com.mnotiass;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class MNotiAssApplication {

    public static void main(String[] args) {
        SpringApplication.run(MNotiAssApplication.class, args);
    }
}
