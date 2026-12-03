package com.operationspilot;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableAsync
@EnableScheduling
public class OperationsPilotApplication {

    public static void main(String[] args) {
        SpringApplication.run(OperationsPilotApplication.class, args);
    }
}
