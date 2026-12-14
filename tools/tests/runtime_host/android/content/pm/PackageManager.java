package android.content.pm;
public class PackageManager {
    public static class NameNotFoundException extends Exception {}
    public ApplicationInfo getApplicationInfo(String pkg,int flags) throws NameNotFoundException {
        if (!"com.f12012.android".equals(pkg)) throw new NameNotFoundException();
        return new ApplicationInfo();
    }
}
