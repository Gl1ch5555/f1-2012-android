package android.content;
import java.io.File;
public class Context {
    private final File dir;
    public final ContentResolver resolver;
    public Context(File dir, ContentResolver resolver){this.dir=dir;this.resolver=resolver;}
    public File getNoBackupFilesDir(){return dir;}
    public ContentResolver getContentResolver(){return resolver;}
}
