package at.technikum.swen3.accesslogworker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class AccessLogWorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(AccessLogWorkerApplication.class, args);
    }

}
