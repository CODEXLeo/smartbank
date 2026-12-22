package com.codexleo.smartbank;

import org.springframework.boot.SpringApplication;

public class TestSmartbankApplication {

	public static void main(String[] args) {
		SpringApplication.from(SmartbankApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
