package io.linkup.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** An explicitly embeddable synthetic screen in the instrumentation APK. */
public final class EmbeddableFixtureActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (getActionBar()!=null) getActionBar().hide();
        boolean secure=getIntent().getBooleanExtra("secure",false);
        if (secure) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        TextView text=new TextView(this);
        text.setText(secure ? "Synthetic protected screen fixture" : "Synthetic LinkUp screen fixture");
        Button button=new Button(this);
        button.setText("Open fixture dialog");
        button.setOnClickListener(clicked->new AlertDialog.Builder(this).setMessage("Different synthetic window").show());
        Button toggle=new Button(this);
        toggle.setText("Toggle fixture flag");
        toggle.setOnClickListener(clicked->text.setText("Synthetic state enabled"));
        Button rename=new Button(this);
        rename.setText("Rename fixture control");
        rename.setOnClickListener(clicked->toggle.setText("Renamed fixture control"));
        EditText note=new EditText(this);
        note.setSingleLine(true);
        note.setHint("Fixture note");
        LinearLayout content=new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER);
        content.setFocusableInTouchMode(true);
        content.addView(text);
        content.addView(button);
        content.addView(toggle);
        content.addView(rename);
        content.addView(note);
        FrameLayout screen=new FrameLayout(this);
        screen.addView(content);
        addOverlayMarker(screen,"Overlay marker",104,14);
        addOverlayMarker(screen,"Partial marker",192,42);
        setContentView(screen);
        content.requestFocus();
    }

    private void addOverlayMarker(FrameLayout screen,String value,int width,int top) {
        TextView marker=new TextView(this);
        marker.setText(value);
        marker.setSingleLine(true);
        float density=getResources().getDisplayMetrics().density;
        var markerParams=new FrameLayout.LayoutParams((int)(width*density),(int)(24*density),Gravity.TOP|Gravity.END);
        markerParams.topMargin=(int)(top*density);
        markerParams.rightMargin=(int)(14*density);
        screen.addView(marker,markerParams);
    }
}
