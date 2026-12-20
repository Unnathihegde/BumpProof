package demo.lib;
public class Builder {
  public static Builder create() { return new Builder(); }
  public Builder step() { return this; }
  public void gone() {}
}
