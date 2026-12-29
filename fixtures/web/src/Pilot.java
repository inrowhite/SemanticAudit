package pilot;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.*;
import java.util.function.Consumer;

public final class Pilot {
    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    public static class Settings {}

    @Mapper
    public interface Tickets {
        @Select("SELECT #{actor} || ':' || #{job}")
        String render(@Param("actor") String actor, @Param("job") String job);
    }

    public static class Checks {
        private final Consumer<String> trace;
        public Checks(Consumer<String> trace) { this.trace = trace; }

        public boolean ready(String operator, String ticket) {
            trace.accept("implicit:" + operator + ":" + ticket);
            return !operator.isBlank() && !ticket.isBlank();
        }

        public void require(String operator, String ticket) {
            trace.accept("explicit:" + operator + ":" + ticket);
            if (operator.isBlank() || ticket.isBlank()) throw new IllegalArgumentException();
        }
    }

    @Service
    public static class Desk {
        private final Tickets mapper;
        private final Checks checks;
        public Desk(Tickets mapper, Checks checks) {
            this.mapper = mapper;
            this.checks = checks;
        }

        @PreAuthorize("@checks.ready(#p1,#p0)")
        public void preview(String ticket, String operator) {
            mapper.render(operator, ticket);
        }

        public void manual(String operator, String ticket) {
            checks.require(operator, ticket);
            mapper.render(operator, ticket);
        }

        public void local(String operator, String ticket) {
            checks.require(operator, ticket);
            this.preview(ticket, operator);
        }
    }

    @RestController
    public static class Counter {
        private final Desk desk;
        private final Checks checks;
        public Counter(Desk desk, Checks checks) {
            this.desk = desk;
            this.checks = checks;
        }

        @GetMapping("/preview")
        public void preview(@RequestParam("actor") String actor, @RequestParam("job") String job) {
            desk.preview(job, actor);
        }

        @GetMapping("/manual")
        public void manual(@RequestParam("actor") String actor, @RequestParam("job") String job) {
            desk.manual(actor, job);
        }

        @GetMapping("/local")
        public void local(@RequestParam("actor") String actor, @RequestParam("job") String job) {
            desk.local(actor, job);
        }

        @GetMapping("/operator-copy")
        public void copy(@RequestParam("actor") String actor, @RequestParam("job") String job,
                         @RequestParam("other") String other) {
            checks.require(other, job);
            desk.preview(job, actor);
        }

        @GetMapping("/ticket-copy")
        public void second(@RequestParam("actor") String actor, @RequestParam("job") String job,
                           @RequestParam("other") String other) {
            checks.require(actor, other);
            desk.preview(job, actor);
        }
    }
}
