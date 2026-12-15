package io.github.joeyzhou.deeptutor;

import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@MapperScan(basePackages = "io.github.joeyzhou.deeptutor", annotationClass = Mapper.class)
@ConfigurationPropertiesScan
public class DeepTutorProApplication {

    public static void main(String[] args) {
        SpringApplication.run(DeepTutorProApplication.class, args);
    }
}
