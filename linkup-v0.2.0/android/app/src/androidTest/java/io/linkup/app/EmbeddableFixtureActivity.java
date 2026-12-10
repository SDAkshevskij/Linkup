package io.linkup.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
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
        if (getIntent().getBooleanExtra("finish_fixture",false)) {
            finishAndRemoveTask();
            return;
        }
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
        setContentView(screen);
        Rect overlay=getIntent().getParcelableExtra("stop_bounds");
        if (!secure && overlay!=null) {
            screen.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(View view,int left,int top,int right,int bottom,
                                                     int oldLeft,int oldTop,int oldRight,int oldBottom) {
                    view.removeOnLayoutChangeListener(this);
                    screen.post(()->addOverlayMarkers(screen,overlay));
                }
            });
        }
        content.requestFocus();
    }

    private void addOverlayMarkers(FrameLayout screen,Rect overlay) {
        int[] origin=new int[2];
        screen.getLocationOnScreen(origin);
        Rect overlap=new Rect(overlay);
        overlap.offset(-origin[0],-origin[1]);
        if (!overlap.intersect(0,0,screen.getWidth(),screen.getHeight())
                || overlap.height()<8 || overlap.width()<4 || overlap.left<4) {
            return;
        }
        int row=overlap.height()/2;
        addMarker(screen,"Overlay marker",overlap.left+1,overlap.top+1,overlap.width()-2,row-1);
        int extension=Math.min(overlap.left,overlap.width()/2);
        addMarker(screen,"Partial marker",overlap.left-extension,overlap.top+row,2*extension,row-1);
    }

    private void addMarker(FrameLayout screen,String text,int left,int top,int width,int height) {
        TextView view=new TextView(this);
        view.setText(text);
        view.setSingleLine(true);
        var params=new FrameLayout.LayoutParams(width,height,Gravity.TOP|Gravity.LEFT);
        params.leftMargin=left;
        params.topMargin=top;
        screen.addView(view,params);
    }
}
