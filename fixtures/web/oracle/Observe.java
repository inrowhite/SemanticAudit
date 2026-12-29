package pilot;

import java.util.*;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.*;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.session.*;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.aop.support.AopUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.HandlerInterceptor;
import jakarta.servlet.http.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import org.sqlite.SQLiteDataSource;
import com.fasterxml.jackson.databind.ObjectMapper;

// Only this controlled harness executes the sample. It never reads the static predictions.
public final class Observe {
    @Intercepts(@Signature(type=Executor.class, method="query",
            args={MappedStatement.class,Object.class,RowBounds.class,ResultHandler.class}))
    public static final class Queries implements Interceptor {
        final List<String> log;
        Queries(List<String> log) { this.log = log; }

        public Object intercept(Invocation invocation) throws Throwable {
            var stmt = (MappedStatement) invocation.getArgs()[0];
            var args = (Map<?,?>) invocation.getArgs()[1];
            var names = stmt.getBoundSql(args).getParameterMappings().stream().map(ParameterMapping::getProperty).toList();
            if (!names.equals(List.of("actor","job"))) throw new AssertionError(names);
            var results = (List<?>) invocation.proceed();
            if (!results.equals(List.of(args.get("actor") + ":" + args.get("job"))))
                throw new AssertionError("Unexpected SQL result");
            log.add("query:" + results.getFirst());
            return results;
        }
    }

    public static void main(String[] args) throws Exception {
        var log = new ArrayList<String>();
        var data = new SQLiteDataSource();
        data.setUrl("jdbc:sqlite::memory:");
        var settings = new Configuration(new Environment("memory", new JdbcTransactionFactory(), data));
        settings.addMapper(Pilot.Tickets.class);
        settings.addInterceptor(new Queries(log));
        settings.setLocalCacheScope(LocalCacheScope.STATEMENT);
        var cases = new LinkedHashMap<String,List<String>>();
        try (var session = new SqlSessionFactoryBuilder().build(settings).openSession();
             var context = new AnnotationConfigApplicationContext()) {
            var checks = new Pilot.Checks(log::add);
            context.register(Pilot.Settings.class);
            context.registerBean("checks", Pilot.Checks.class, () -> checks);
            context.registerBean(Pilot.Desk.class, () -> new Pilot.Desk(session.getMapper(Pilot.Tickets.class), checks));
            context.refresh();
            var desk = context.getBean(Pilot.Desk.class);
            if (!AopUtils.isAopProxy(desk)) throw new AssertionError("Service proxy not installed");
            var mvc = MockMvcBuilders.standaloneSetup(new Pilot.Counter(desk, checks))
                    .addInterceptors(new HandlerInterceptor() {
                        @Override public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
                            log.add("mvc:" + req.getRequestURI());
                            return true;
                        }
                    }).build();
            for (String route : List.of("/preview","/manual","/local","/operator-copy","/ticket-copy")) {
                log.clear();
                var response = mvc.perform(get(route).param("actor","A").param("job","J").param("other","B"))
                        .andReturn().getResponse();
                if (response.getStatus() != 200 || !log.contains("query:A:J")) throw new AssertionError(route);
                cases.put(route, List.copyOf(log));
            }
            // A rejected invalid print request must stop before the mapper.
            for (String route : List.of("/manual","/preview","/local")) {
                log.clear();
                try {
                    mvc.perform(get(route).param("actor","A").param("job",""));
                    throw new AssertionError("Expected input rejection");
                } catch (jakarta.servlet.ServletException e) {
                    if (!(e.getCause() instanceof IllegalArgumentException ||
                            e.getCause() instanceof org.springframework.security.access.AccessDeniedException)) throw e;
                    if (log.size() != 2 || !log.getLast().endsWith(":A:")) throw new AssertionError(log);
                }
                cases.put("blank" + route, List.copyOf(log));
            }
        }
        System.out.println(new ObjectMapper().writeValueAsString(cases));
    }
}
