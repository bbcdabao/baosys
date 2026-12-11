package baosys.manager;

import baosys.common.resource.security.EnableResourceSecurity;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@MapperScan("baosys.manager.infra.database.mapper")
@SpringBootApplication
@EnableResourceSecurity
public class ManagerApplication {

    public static void main(String[] args) {
        SpringApplication.run(ManagerApplication.class, args);
    }
}
