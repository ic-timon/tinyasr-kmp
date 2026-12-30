package spike.consumer;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

public final class ProbeActivity extends Activity {
  @Override public void onCreate(Bundle state) {
    super.onCreate(state);
    int value = spike.StubKt.stubValue();
    if (value != 42) throw new AssertionError("JNI returned " + value);
    Log.i("G0Fixture", "JNI returned 42");
    TextView label = new TextView(this);
    label.setText("G0 fixture JNI returned 42");
    setContentView(label);
  }
}
