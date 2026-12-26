package com.loomai.control;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class LoomControlApplication {
    public static void main(String[] args) {
        SpringApplication.run(LoomControlApplication.class, args);
    }
}
