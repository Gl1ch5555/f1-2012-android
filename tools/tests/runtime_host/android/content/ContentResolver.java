package android.content;
import java.io.*;
import android.net.Uri;
public class ContentResolver {
    private InputStream input;
    public ContentResolver(InputStream in){input=in;}
    public InputStream openInputStream(Uri uri){return input;}
}
