package com.f12012.android;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import android.net.Uri;
import android.content.*;
public class InstallerHostCheck {
    static void eq(boolean condition,String desc){if(!condition)throw new AssertionError(desc);}
    static Context make(InputStream in, Path p) {return new Context(p.toFile(),new ContentResolver(in));}
    public static void main(String[] a) throws Exception {
        Path src=Path.of(a[0]).toRealPath();
        System.setProperty("test.donor",src.toString());
        Path packaged=Path.of(a[1]).toRealPath();
        String renderer=TrustedRuntimeManifest.RENDERER.name;
        System.setProperty("test.native",packaged.toString());
        Path sandbox=Files.createTempDirectory("paddock-trusted-runtime");
        Path app=Files.createDirectory(sandbox.resolve("app"));
        Path oldGame=Files.writeString(app.resolve("game-sentinel"),"private game folder marker");
        Context shortInput=make(new ByteArrayInputStream(new byte[]{0x50,0x4b,0,0}),app);
        try { TrustedRuntime.install(shortInput,new Uri("content")); throw new AssertionError("wrong APK accepted"); }
        catch(IOException expected) { System.out.println("PASS wrong/short APK rejected before installation"); }
        eq(!TrustedRuntime.isInstalled(shortInput),"wrong APK changed runtime");
        Context nonContent=make(Files.newInputStream(src),app);
        try {TrustedRuntime.install(nonContent,new Uri("file"));throw new AssertionError("non-SAF input accepted");}
        catch(IOException expected) {System.out.println("PASS non-content URI rejected");}
        Context legit=make(Files.newInputStream(src),app);
        TrustedRuntime.install(legit,new Uri("content"));
        eq(TrustedRuntime.isInstalled(legit),"official original sample not installed");
        for (TrustedRuntimeManifest.Entry e:TrustedRuntimeManifest.LIBRARIES) {
            File f=TrustedRuntime.verified(legit,e.name);
            eq(f.isFile() && f.length()==e.bytes,"missing verified library");
            eq((((Integer)Files.getAttribute(f.toPath(),"unix:mode")) & 0222)==0,"not read-only");
        }
        System.out.println("PASS official SHA-pinned APK extracted exactly "+TrustedRuntimeManifest.LIBRARIES.length+" allowlisted ELF modules; re-hash passed");
        File main=TrustedRuntime.verified(legit,"libmain.so");
        eq(main.getAbsolutePath().equals(TrustedRuntime.mainPath(legit)),"SDL main mismatch");
        try { TrustedRuntime.verified(legit,"libmain_stub.so"); throw new AssertionError("unlisted accepted"); }
        catch(IOException expected) {System.out.println("PASS unlisted module rejected");}
        TrustedRuntime.install(make(InputStream.nullInputStream(),app),new Uri("content"));
        eq(Files.readString(oldGame).equals("private game folder marker"),"changed game data");
        try(var entries=Files.list(app)) {eq(entries.count()==2,"unexpected persistent output");}
        System.out.println("PASS second install kept existing verified runtime and did not modify game-data marker");
        eq(TrustedRuntimeManifest.LIBRARIES.length==7,"wrong number of donor libraries");
        eq(!Files.exists(main.toPath().getParent().resolve(renderer)),"donor GPU must never be copied");
        eq(TrustedRuntime.verified(legit,renderer).toPath().equals(packaged.resolve(renderer)), "wrong renderer");
        Context installed=make(InputStream.nullInputStream(),Files.createDirectory(sandbox.resolve("installed")));
        eq(TrustedRuntime.hasDonor(installed),"installed donor not offered");
        TrustedRuntime.installFromInstalled(installed);
        eq(TrustedRuntime.isInstalled(installed),"installed APK path failed");
        System.out.println("PASS installed original package and separate renderer");
        Path temp=Files.createDirectory(sandbox.resolve("damaged"));
        Files.copy(packaged.resolve(renderer),temp.resolve(renderer));
        try(var out=new RandomAccessFile(temp.resolve(renderer).toFile(),"rw")) {
            int b=out.read(); out.seek(0); out.write(b ^ 1);
        }
        System.setProperty("test.native",temp.toString());
        try {TrustedRuntime.verified(installed,renderer);throw new AssertionError("corrupt packaged GPU accepted");}
        catch(IOException expected) {System.out.println("PASS tampered GPU rejected, including same length");}
        System.setProperty("test.native",packaged.toString());
        Path copied=TrustedRuntime.verified(installed,"libmain.so").toPath().getParent();
        Files.copy(temp.resolve(renderer),copied.resolve(renderer));
        TrustedRuntime.loadGame(installed);
        eq(Recorder.order.size()==6,"load count");
        eq(Recorder.order.get(4).equals(packaged.resolve(renderer)),"did not use packaged GPU");
        eq(Recorder.order.get(5).equals(copied.resolve("libmain.so")),"game before GPU");
        System.out.println("PASS GameActivity -> loadGame: system packaged GPU before game; donor-directory impostor ignored");
    }
}
