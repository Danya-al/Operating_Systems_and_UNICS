package ru.tsu.unixlab4;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;

@SpringBootApplication
public class UnixLabApplication {

    public static void main(String[] args) {
        SpringApplication.run(UnixLabApplication.class, args);
    }

    @Bean
    NewTopic wavJobsTopic(@Value("${lab.topic}") String topic,
                        @Value("${lab.partitions}") int partitions) {
        return TopicBuilder.name(topic).partitions(partitions).replicas(1).build();
    }
}
