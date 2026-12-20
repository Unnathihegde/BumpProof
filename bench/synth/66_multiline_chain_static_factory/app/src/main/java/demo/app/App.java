package demo.app;
import demo.lib.Builder;
public class App {
  public void run() {
    Builder.create()
      .step()
      .gone();
  }
}
