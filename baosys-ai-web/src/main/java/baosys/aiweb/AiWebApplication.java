package baosys.aiweb;

import baosys.common.gateway.security.EnableGatewaySecurity;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@EnableGatewaySecurity
public class AiWebApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiWebApplication.class, args);
    }
}
