package com.campusflow.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;

/**
 * ShedLock refuses to lock a method that returns a primitive: the job then fails on every run and
 * never does its work (it happened to the meetup reminders). Every locked job must return void.
 */
class SchedulerLockContractTest {

    @Test
    void everyLockedJobReturnsVoid() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter((reader, factory) ->
                reader.getAnnotationMetadata().hasAnnotatedMethods(SchedulerLock.class.getName()));

        int locked = 0;
        List<String> wrong = new ArrayList<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents("com.campusflow")) {
            for (Method method : Class.forName(candidate.getBeanClassName()).getDeclaredMethods()) {
                if (method.isAnnotationPresent(SchedulerLock.class)) {
                    locked++;
                    if (method.getReturnType() != void.class) {
                        wrong.add(method.getDeclaringClass().getSimpleName() + "." + method.getName());
                    }
                }
            }
        }
        assertThat(locked).as("locked jobs found").isGreaterThanOrEqualTo(4);
        assertThat(wrong).as("locked jobs that return a value").isEmpty();
    }
}
