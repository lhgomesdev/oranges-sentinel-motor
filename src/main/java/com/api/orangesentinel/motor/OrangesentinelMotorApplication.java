package com.api.orangesentinel.motor;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class OrangesentinelMotorApplication {

	public static void main(String[] args) {
		SpringApplication.run(OrangesentinelMotorApplication.class, args);
	}

}
