package dev.lsiwo.motionfg.research;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.util.List;

public final class ProbeInstrumentation extends Instrumentation {
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override public void onStart() {
        Bundle output=new Bundle();
        try {
            List<String> timings=Mfm1CpuProbe.run(getContext().getAssets());
            output.putString("stream",String.join("\n",timings)+"\nMFM1_CPU_PARITY_PASS\n");
            finish(Activity.RESULT_OK,output);
        } catch (Exception | LinkageError error) {
            output.putString("stream","MFM1_CPU_PARITY_FAIL "+error+"\n");
            finish(Activity.RESULT_CANCELED,output);
        }
    }
}
