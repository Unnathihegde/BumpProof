package demo.app;
import demo.lib.Api;
@interface Slf4j {}
@interface Data {}
@Slf4j
@Data
public class App {
  private static final class Log { void info(String s) {} }
  private static final Log log = new Log();
  public void run(Api a) {
    a.used();
    log.info("ok");
  }
}
