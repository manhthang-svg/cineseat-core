package com.manhthang.cineseat;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class CineseatApplication {

	public static void main(String[] args) {
		SpringApplication.run(CineseatApplication.class, args);
	}

}
