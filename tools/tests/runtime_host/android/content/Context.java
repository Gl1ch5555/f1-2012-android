package android.content;
import java.io.File;
public class Context {
    public android.content.pm.ApplicationInfo getApplicationInfo(){return new android.content.pm.ApplicationInfo();}
    public android.content.pm.PackageManager getPackageManager(){return new android.content.pm.PackageManager();}
    private final File dir;
    public final ContentResolver resolver;
    public Context(File dir, ContentResolver resolver){this.dir=dir;this.resolver=resolver;}
    public File getNoBackupFilesDir(){return dir;}
    public ContentResolver getContentResolver(){return resolver;}
}
