package spike.consumer;
import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

// No internal Kotlin API or native call. This APK is a package-only
// consumer; actual device execution and public facade are later gates.
public final class ProbeActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView view = new TextView(this);
        view.setText("TinyASR AAR packaging check; no native execution");
        setContentView(view);
    }
}
