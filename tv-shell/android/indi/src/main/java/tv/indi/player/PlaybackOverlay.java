package tv.indi.player;

import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import java.util.Locale;
import static tv.indi.player.Tv.*;

/** Controls for a single player. Grid navigation stays independent. */
final class PlaybackOverlay extends FrameLayout {
    private static final int SCALE=10000;
    private final Playback host;
    private final Playback.Pane pane;
    private final boolean live;
    private final TextView eyebrow,title,elapsed,total,fit,primary,previous,next,detail;
    private final SeekBar timeline;
    private final Transport transport;
    private final Runnable tick=this::refresh;
    private final Runnable hide=this::dismiss;
    private boolean dragging,liveLeft,leftPaused;
    private TextView pauseKey,pauseHint;
    private long target=-1,lastStep;
    private int held;

    PlaybackOverlay(Playback a,Playback.Pane p){
        super(a);
        host=a;pane=p;live=p.item.live();
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        View shade=new View(a);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0x00000000,0x55000000,0xb0000000,0xe6000000,0xfa000000}));
        addView(shade,new LayoutParams(MATCH,a.d(235),Gravity.BOTTOM));
        eyebrow=label("",32,178,896,25,14,MINT,true);
        title=label(p.item.name,31,153,897,44,30,TEXT,true);

        elapsed=label("",24,105,78,42,15,TEXT,true);
        total=label("",858,105,78,42,15,TEXT,true);
        elapsed.setGravity(Gravity.CENTER);total.setGravity(Gravity.CENTER);
        timeline=new SeekBar(a);
        timeline.setContentDescription("Seek");
        timeline.setMax(SCALE);timeline.setFocusable(false);
        timeline.setProgressTintList(ColorStateList.valueOf(MINT));
        timeline.setThumbTintList(ColorStateList.valueOf(MINT));
        timeline.setProgressBackgroundTintList(ColorStateList.valueOf(0x60ffffff));
        timeline.setSecondaryProgressTintList(ColorStateList.valueOf(0x98ffffff));
        timeline.setPadding(a.d(8),0,a.d(8),0);
        place(timeline,104,105,752,42);
        timeline.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onStartTrackingTouch(SeekBar bar){
                cancelPreview();dragging=true;host.ui.removeCallbacks(hide);
            }
            @Override public void onProgressChanged(SeekBar bar,int value,boolean user){
                if(!user||!canSeek())return;
                target=Math.round(duration()*(value/(double)SCALE));
                // Accessibility services can set the progress directly without a drag.
                if(dragging)refresh();else commit();
            }
            @Override public void onStopTrackingTouch(SeekBar bar){dragging=false;commit();}
        });
        timeline.setOnTouchListener((v,e)->{
            if(e.getActionMasked()==MotionEvent.ACTION_CANCEL)cancelPreview();
            return false;
        });

        transport=new Transport();
        place(transport,32,60,44,44);
        transport.setOnClickListener(v->host.press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        primary=hint("OK","",94,40,live?122:97,()->host.press(KeyEvent.KEYCODE_DPAD_CENTER));
        int start=live?254:251;
        previous=cap("←",start,35);
        next=cap("→",start+40,35);
        detail=label("",start+85,60,140,44,15,TEXT,false);
        previous.setOnClickListener(v->step(-10000));
        next.setOnClickListener(v->step(10000));
        detail.setOnClickListener(v->step(10000));
        if(live){
            pauseKey=cap("Hold ←",235,69);
            pauseHint=label("Pause",313,60,68,44,15,TEXT,false);
            pauseKey.setOnClickListener(v->host.press(KeyEvent.KEYCODE_MEDIA_PAUSE));
            pauseHint.setOnClickListener(v->host.press(KeyEvent.KEYCODE_MEDIA_PAUSE));
            hint("Hold OK","Search",509,75,86,()->host.search(host::watching));
            total.setOnClickListener(v->{
                if(canSeek()){target=duration();commit();}
            });
        }
        hint("↩","Back",701,37,65,a::onBackPressed);
        fit=label(a.videoZoom()?"Fill (crop)":"Fit",816,60,112,44,15,TEXT,true);
        fit.setGravity(Gravity.CENTER);
        fit.setBackground(a.shape(0x36ffffff,10,0));
        fit.setContentDescription(a.videoZoom()?"Show the full picture":"Fill screen and crop edges");
        fit.setOnClickListener(v->{a.toggleVideoFit();a.watching();});
    }

    private boolean liveNavigation(){return live&&!pane.paused;}
    private void step(long delta){
        if(liveNavigation()){host.openGuide(pane.item);return;}
        if(canSeek()){target=Math.max(0,Math.min(duration(),position()+delta));commit();}
        else reveal();
    }
    private void place(View child,int x,int bottom,int w,int h){
        LayoutParams lp=new LayoutParams(host.dx(x+w)-host.dx(x),host.d(h),Gravity.LEFT|Gravity.BOTTOM);
        lp.leftMargin=host.dx(x);lp.bottomMargin=host.d(bottom-h);
        addView(child,lp);
    }
    private TextView label(String text,int x,int bottom,int w,int h,int size,int color,boolean bold){
        TextView t=host.label(text,size,color,bold);
        place(t,x,bottom,w,h);return t;
    }
    private TextView cap(String text,int x,int w){
        TextView t=label(text,x,52,w,28,text.length()==1?20:14,TEXT,true);
        t.setGravity(Gravity.CENTER);t.setBackground(host.shape(0x36ffffff,6,0));return t;
    }
    private TextView hint(String key,String name,int x,int w,int space,Runnable action){
        TextView k=cap(key,x,w);
        TextView t=label(name,x+w+9,60,space,44,15,TEXT,false);
        k.setOnClickListener(v->action.run());t.setOnClickListener(v->action.run());return t;
    }
    private final class Transport extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path triangle=new Path();
        boolean play;
        Transport(){
            super(PlaybackOverlay.this.host);
            triangle.moveTo(17,12);triangle.lineTo(32,22);triangle.lineTo(17,32);triangle.close();
        }
        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);
            float size=Math.min(getWidth(),getHeight());
            canvas.save();canvas.translate((getWidth()-size)/2,(getHeight()-size)/2);
            canvas.scale(size/44f,size/44f);
            paint.setColor(MINT);canvas.drawCircle(22,22,22,paint);paint.setColor(INK);
            if(play)canvas.drawPath(triangle,paint);
            else{
                canvas.drawRoundRect(15,13,20,31,1,1,paint);
                canvas.drawRoundRect(24,13,29,31,1,1,paint);
            }
            canvas.restore();
        }
    }

    private long duration(){return pane.player==null?0:Math.max(0,pane.player.getDuration());}
    private long position(){return pane.player==null?0:Math.max(0,pane.player.getCurrentPosition());}
    private boolean canSeek(){
        ExoPlayer p=pane.player;
        // A finite MP4 served under a channel URL is not a DVR window.
        return p!=null&&duration()>0&&p.isCurrentMediaItemSeekable()&&(!live||p.isCurrentMediaItemLive());
    }
    private static String clock(long ms){
        long seconds=Math.max(0,ms)/1000;
        return seconds<3600?String.format(Locale.US,"%02d:%02d",seconds/60,seconds%60):
            String.format(Locale.US,"%d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60);
    }
    private static void write(TextView t,String s){
        if(!s.contentEquals(t.getText()))t.setText(s);
    }
    private void move(TextView t,int x){
        LayoutParams lp=(LayoutParams)t.getLayoutParams();
        if(lp.leftMargin!=host.dx(x)){lp.leftMargin=host.dx(x);t.setLayoutParams(lp);}
    }
    private void shift(TextView text,int bottom){
        LayoutParams lp=(LayoutParams)text.getLayoutParams();
        int y=host.d(bottom)-lp.height;
        if(lp.bottomMargin!=y){lp.bottomMargin=y;text.setLayoutParams(lp);}
    }
    private boolean ended(){
        return pane.player!=null&&pane.player.getPlaybackState()==Player.STATE_ENDED;
    }
    private boolean current(){
        return host.controls==this&&host.full&&host.front;
    }
    private void refresh(){
        host.ui.removeCallbacks(tick);
        if(!current()||getVisibility()!=VISIBLE)return;
        ExoPlayer player=pane.player;
        boolean seek=canSeek(),done=ended(),play=pane.paused||done;
        boolean ready=player!=null&&player.getPlaybackState()==Player.STATE_READY;
        boolean showTime=seek||!live;
        int visibility=showTime?VISIBLE:GONE;
        timeline.setVisibility(visibility);timeline.setEnabled(seek);
        elapsed.setVisibility(visibility);total.setVisibility(visibility);
        shift(eyebrow,showTime?178:139);shift(title,showTime?153:114);
        long end=duration(),at=target>=0?target:position();
        if(showTime){
            if(!dragging)timeline.setProgress(end>0?(int)Math.round((double)at*SCALE/end):0);
            if(end>0)timeline.setSecondaryProgress((int)(player.getBufferedPosition()*(double)SCALE/end));
            write(elapsed,live?"−"+clock(end-at):clock(at));
            write(total,live?"LIVE":end>0?clock(end):"--:--");
            if(live)total.setTextColor(MINT);
        }
        String state=pane.failed?"Unavailable":target>=0?"Seeking":done?"Finished":pane.paused?"Paused":
            ready?live?"●   LIVE TV":"Now playing":"Loading";
        String context=live&&!pane.item.num.isEmpty()?"     /     Channel "+pane.item.num:"";
        if(live&&!pane.item.now.isEmpty())context+="     •     "+pane.item.now;
        write(eyebrow,state+context);
        write(primary,pane.failed?"Retry":done?"Replay":play?"Play":live?"Channels":"Pause");
        String size=host.videoZoom()?"Fill":"Fit";
        write(fit,pane.paused?"↑   "+size:live?size:"Menu  ·  "+size);
        if(live){
            boolean normal=liveNavigation();
            pauseKey.setVisibility(normal?VISIBLE:GONE);
            pauseHint.setVisibility(normal?VISIBLE:GONE);
            move(next,normal?383:294);
            move(detail,normal?427:339);
        }
        previous.setVisibility(liveNavigation()?GONE:VISIBLE);
        write(detail,liveNavigation()?"Guide":seek?"Seek 10s":"Seek unavailable");
        if(transport.play!=play||transport.getContentDescription()==null){
            transport.play=play;transport.invalidate();transport.setContentDescription(play?"Play":"Pause");
        }
        if((!play||!ready&&!done)&&!dragging&&target<0&&!pane.failed)host.ui.postDelayed(tick,ready?500:250);
    }
    void reveal(){
        if(!current())return;
        setVisibility(VISIBLE);refresh();
        host.ui.removeCallbacks(hide);
        if(!pane.paused&&!ended()&&!dragging&&target<0)host.ui.postDelayed(hide,3500);
    }
    void dismiss(){
        host.ui.removeCallbacks(hide);host.ui.removeCallbacks(tick);
        setVisibility(GONE);
    }
    void changed(){
        if(!current())return;
        if(pane.failed||ended())reveal();
        else if(getVisibility()==VISIBLE)refresh();
    }
    boolean cancelPreview(){
        if(held==0&&!dragging&&target<0)return false;
        dragging=false;held=0;target=-1;reveal();return true;
    }
    private void commit(){
        long to=target;
        held=0;dragging=false;target=-1;
        if(current()&&to>=0&&canSeek()){
            if(live&&to>=duration()-1000)pane.player.seekToDefaultPosition();
            else pane.player.seekTo(Math.min(duration(),to));
        }
        reveal();
    }
    boolean dispatchSeek(KeyEvent e){
        int key=e.getKeyCode();
        if(key==KeyEvent.KEYCODE_INFO){
            if(e.getAction()==KeyEvent.ACTION_DOWN)reveal();
            return true;
        }
        boolean left=key==KeyEvent.KEYCODE_DPAD_LEFT,right=key==KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean rewind=key==KeyEvent.KEYCODE_MEDIA_REWIND,forward=key==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
        // Normal live Left/Right still select the previous channel and guide.
        // In a paused DVR window they scrub until playback resumes.
        if(!left&&!right&&!rewind&&!forward)return false;
        // A quick Left still recalls the previous channel. A held Left pauses
        // on five-button remotes. Consume its release before enabling scrubbing.
        if(left&&live&&(liveLeft||liveNavigation())){
            if(e.getAction()==KeyEvent.ACTION_DOWN){
                if(e.getRepeatCount()==0){liveLeft=true;leftPaused=false;}
                else if(liveLeft&&!leftPaused){
                    leftPaused=true;host.press(KeyEvent.KEYCODE_MEDIA_PAUSE);
                }
            }else{
                boolean previousChannel=liveLeft&&!leftPaused&&!e.isCanceled();
                liveLeft=false;leftPaused=false;
                if(previousChannel){
                    if(host.previous!=null)host.press(key);
                    else reveal();
                }
            }
            return true;
        }
        if(right&&held!=key&&liveNavigation())return false;
        if(e.getAction()==KeyEvent.ACTION_UP){
            if(held==key){if(e.isCanceled())cancelPreview();else commit();}
            return true;
        }
        if(dragging||!canSeek()){reveal();return true;}
        int repeat=e.getRepeatCount();
        if(repeat!=0&&(key!=held||e.getEventTime()-lastStep<130))return true;
        lastStep=e.getEventTime();held=key;
        long delta=repeat>=20?60000:repeat>=6?30000:10000;
        target=Math.max(0,Math.min(duration(),(target>=0?target:position())+(left||rewind?-delta:delta)));
        reveal();return true;
    }
}
