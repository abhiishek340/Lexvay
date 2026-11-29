package com.lexvay;

import com.lexvay.common.DatabaseMigration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class LexvayApplication {

    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals(DatabaseMigration.COMMAND)) {
            DatabaseMigration.migrateFromEnvironment();
            return;
        }
        SpringApplication.run(LexvayApplication.class, args);
    }
}
