package com.goingon.reketbackend;

import org.springframework.boot.SpringApplication;

public class TestReketBackendApplication {

    public static void main(String[] args) {
        SpringApplication.from(ReketBackendApplication::main).with(TestcontainersConfiguration.class).run(args);
    }

}
