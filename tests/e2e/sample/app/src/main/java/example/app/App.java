package example.app;

import example.lib.Foo;
import example.lib.Newer;

public class App {
    public void run() {
        Foo foo = new Foo();
        foo.removeMe();
        foo.keepMe();
        Foo.Inner inner = new Foo.Inner();
        inner.ping();
        Foo withInt = new Foo(7);
        Newer newer = new Newer();
        newer.hello();
        undefinedHelper();
    }
}
