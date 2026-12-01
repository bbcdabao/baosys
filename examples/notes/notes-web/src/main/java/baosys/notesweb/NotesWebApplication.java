package baosys.notesweb;

import baosys.common.security.annotation.EnableAuthenticationCheck;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@EnableAuthenticationCheck
public class NotesWebApplication {

    public static void main(String[] args) {
        SpringApplication.run(NotesWebApplication.class, args);
    }
}
