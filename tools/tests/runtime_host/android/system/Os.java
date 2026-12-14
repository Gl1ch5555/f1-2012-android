package android.system;
import java.io.*;
import java.nio.file.*;
public class Os {
    public static class Stat { public int st_mode; }
    public static Stat stat(String path) throws IOException {
        Stat f=new Stat();f.st_mode=(Integer)Files.getAttribute(Path.of(path),"unix:mode"); return f;
    }
}
