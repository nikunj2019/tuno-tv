package tv.indi.player;

import android.app.*;
import android.os.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.*;
import android.content.*;
import java.util.concurrent.*;
import com.bumptech.glide.Glide;

abstract class Tv extends Activity {
    static final int INK=0xff070e18, CARD=0xec1b2836, MINT=0xff69f8d1, TEXT=0xfff5f8fc, SUB=0xffbfcede;
    static final int MATCH=-1, WRAP=-2;
    FrameLayout root,video,layer;
    SharedPreferences pref;
    Handler ui=new Handler(Looper.getMainLooper());
    ExecutorService pool=Executors.newFixedThreadPool(5);
    int page=0;
    Runnable back;
    float scale;
    int windowWidth,windowHeight;
    Runnable redraw;
    private void viewport(int width,int height){
        windowWidth=Math.max(1,width);
        windowHeight=Math.max(1,height);
        scale=Math.min(windowWidth/960f,windowHeight/540f);
    }
    int vw(){return 960;}
    int vh(){return Grid.logicalHeight(windowWidth,windowHeight);}
    // Absolute horizontal placements span an ultrawide window. Fonts, icons and
    // vertical dimensions keep their natural scale so no text is stretched.
    int dx(int n){return n<0?n:Math.round(windowWidth*n/960f);}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().getDecorView().setSystemUiVisibility(5894);
        android.util.DisplayMetrics initial=getResources().getDisplayMetrics();
        viewport(initial.widthPixels,initial.heightPixels);
        pref=getSharedPreferences("preferences",MODE_PRIVATE);
        root=new FrameLayout(this);root.setBackgroundColor(INK);
        root.addView(video=new FrameLayout(this),MATCH,MATCH);
        root.addView(layer=new FrameLayout(this),MATCH,MATCH);
        // Resource metrics are an estimate before layout. The window can also
        // resize without recreating the Activity (foldables and multi-window).
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int w=r-l,h=b-t;
            if(w<=0||h<=0||(windowWidth==w&&windowHeight==h))return;
            viewport(w,h);
            Runnable render=redraw;
            if(render!=null)later(page,()->{if(redraw==render)render.run();});
        });
        setContentView(root);
    }
    @Override public void onWindowFocusChanged(boolean f){
        super.onWindowFocusChanged(f);
        if(f)getWindow().getDecorView().setSystemUiVisibility(5894);
    }
    int d(int n){return n<0?n:Math.round(scale*n);}
    void box(ViewGroup parent,View v,int x,int y,int w,int h){
        boolean wide=parent==layer;
        int width=wide&&w>0&&w!=h?dx(x+w)-dx(x):d(w);
        FrameLayout.LayoutParams l=new FrameLayout.LayoutParams(width,d(h));
        l.leftMargin=wide?dx(x):d(x);l.topMargin=d(y);parent.addView(v,l);
    }
    GradientDrawable shape(int color,int radius,int border){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(d(radius));
        if(border!=0)g.setStroke(d(2),border);return g;
    }
    TextView label(String title,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(title);t.setTextColor(color);t.setTextSize(0,d(size));
        t.setGravity(Gravity.CENTER_VERTICAL);t.setIncludeFontPadding(false);
        t.setTypeface(Typeface.create("sans-serif",bold?Typeface.BOLD:Typeface.NORMAL));
        t.setSingleLine();t.setEllipsize(TextUtils.TruncateAt.END);return t;
    }
    TextView text(String s,int x,int y,int w,int h,int size,int color,boolean bold){
        TextView t=label(s,size,color,bold);box(layer,t,x,y,w,h);return t;
    }
    void select(TextView t,boolean focus){
        t.setBackground(shape(focus?MINT:CARD,9,0));t.setTextColor(focus?INK:TEXT);
        t.animate().scaleX(focus?1.026f:1f).scaleY(focus?1.026f:1f).setDuration(115).start();
    }
    TextView button(String title,int x,int y,int w,int h,Runnable action){
        TextView t=text(title,x,y,w,h,16,TEXT,true);
        t.setPadding(d(7),0,d(7),0);t.setGravity(Gravity.CENTER);t.setFocusable(true);
        t.setClickable(true);t.setOnClickListener(v->action.run());
        t.setOnFocusChangeListener((v,f)->select(t,f));select(t,false);return t;
    }
    EditText input(String hint,String value,int x,int y,int w){
        EditText e=new EditText(this);e.setHint(hint);e.setText(value);e.setSingleLine();
        e.setTextSize(0,d(17));e.setTextColor(TEXT);e.setHintTextColor(SUB);
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.setPadding(d(13),0,d(13),0);e.setBackground(shape(CARD,9,0));
        e.setOnFocusChangeListener((v,f)->e.setBackground(shape(CARD,9,f?MINT:0)));
        box(layer,e,x,y,w,46);return e;
    }
    void art(String url,int x,int y,int w,int h){
        ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        box(layer,image,x,y,w,h);
        image.setImageResource(R.drawable.cinema);
        if(url.startsWith("https://")||url.startsWith("http://"))
            Glide.with(this).load(url).placeholder(shape(0xff1a2b40,12,0)).error(shape(0xff1a2b40,12,0)).centerCrop().into(image);
    }
    void fade(int start,int end,int x,int y,int w,int h,boolean down){
        View v=new View(this);v.setBackground(new GradientDrawable(down?GradientDrawable.Orientation.TOP_BOTTOM:GradientDrawable.Orientation.LEFT_RIGHT,new int[]{start,end}));
        box(layer,v,x,y,w,h);
    }
    void clear(Runnable onBack){
        page++;back=onBack;redraw=null;
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(root.getWindowToken(),0);
        layer.removeAllViews();layer.setBackgroundColor(0);
    }
    void screen(Runnable onBack,boolean hills){
        clear(onBack);layer.setBackgroundColor(INK);
        if(hills){art("",0,0,MATCH,MATCH);fade(0xf5050c17,0x21050912,0,0,MATCH,MATCH,false);}
        ImageView brand=new ImageView(this);brand.setImageResource(R.drawable.indi);
        box(layer,brand,30,17,38,38);
        text("Indi TV",71,14,115,43,25,TEXT,true);
        TextClock clock=new TextClock(this);clock.setTextColor(TEXT);clock.setTextSize(0,d(16));
        clock.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);box(layer,clock,808,16,116,36);
    }
    void hint(String s){text(s,36,vh()-49,888,32,14,SUB,false);}
    void say(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    void later(int mark,Runnable task){ui.post(()->{if(page==mark&&!isFinishing()&&!isDestroyed())task.run();});}
    @Override public void onBackPressed(){if(back!=null)back.run();else finish();}
    @Override protected void onDestroy(){page++;ui.removeCallbacksAndMessages(null);pool.shutdownNow();super.onDestroy();}
}
