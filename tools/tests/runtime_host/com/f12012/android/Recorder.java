package com.f12012.android;
import java.nio.file.*;
final class Recorder {
    static final java.util.List<Path> order=new java.util.ArrayList<>();
    static void load(String path) {order.add(Path.of(path));}
}
