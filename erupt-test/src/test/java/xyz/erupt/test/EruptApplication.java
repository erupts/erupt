package xyz.erupt.test;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.Import;
import xyz.erupt.core.annotation.EruptScan;
import xyz.erupt.security.config.EruptSecurityProp;
import xyz.erupt.security.service.OperationService;

@SpringBootApplication
@EruptScan
@EntityScan
// writes the operation log; the rest of erupt-security stays out, the HTTP tests call the API without signing in
@Import({OperationService.class, EruptSecurityProp.class})
public class EruptApplication {

    public static void main(String[] args) {
        SpringApplication.run(EruptApplication.class, args);
    }

}
