package com.cloudcockpit.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class GatewayApplication {

    public static void main(String[] args) {
        // Log truy cập của Reactor Netty: mỗi request agent một dòng (đường dẫn, mã trạng thái, thời gian xử lý)
        if (System.getProperty("reactor.netty.http.server.accessLog.enabled") == null) {
            System.setProperty("reactor.netty.http.server.accessLog.enabled", "true");
        }
        SpringApplication.run(GatewayApplication.class, args);
    }
}
