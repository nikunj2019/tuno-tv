package tv.indi.player;


import android.widget.*;
import android.view.*;
import androidx.media3.common.*;
import androidx.media3.datasource.*;
import androidx.media3.exoplayer.*;
import androidx.media3.exoplayer.source.*;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.AspectRatioFrameLayout;
import java.util.*;
import okhttp3.HttpUrl;
import static tv.indi.player.Portal.*;
import org.tvshell.iptvnator.backend.StalkerIdentity;

abstract class Playback extends Tv {
    Portal portal;
    boolean expanded,front=true;
    int focus=0;
    String scope="";
    final List<Item> channels=new ArrayList<>();
    final ArrayList<Pane> panes=new ArrayList<>();
    Item previous;
    String digits="";
    Runnable jump,hideControls;
    PlaybackOverlay controls;
    boolean dispatchSeek(KeyEvent event){
        if(controls!=null)return controls.dispatchSeek(event);
        if(panes.size()>1&&event.getKeyCode()==KeyEvent.KEYCODE_INFO){
            if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0)watching();
            return true;
        }
        return false;
    }
    List<Item> channelOrder(){return channels;}
    List<Item> recentChannels(){
        List<Item> recent=new ArrayList<>();
        List<History.Record> ids=History.read(pref.getString(scope+"recent","[]"));
        if(ids.isEmpty()){
            String id=pref.getString(scope+"last","");
            for(Item i:channels)if(i.id.equals(id)){recent.add(i);break;}
        }else{
            Map<String,Item> byId=new HashMap<>();
            for(Item i:channels)byId.put(i.id,i);
            for(History.Record r:ids){
                Item i=byId.get(r.id);if(i!=null&&r.matches(i))recent.add(i);
            }
        }
        return recent;
    }
    void leavePlayback(){home();}
    boolean videoZoom(){return pref.getBoolean("videoZoom",false);}
    String videoFitLabel(){return "Video size     "+(videoZoom()?"Fill (crop)":"Fit (full picture)");}
    void toggleVideoFit(){
        pref.edit().putBoolean("videoZoom",!videoZoom()).apply();
        for(Pane p:panes)p.applyFit(panes.size()==1||expanded);
    }
    abstract void home();
    abstract void switcher();
    abstract void search(Runnable back);
    abstract void mixer();
    abstract void star(Item i);
    abstract void openGuide(Item i);
    static boolean same(HttpUrl a,HttpUrl b){
        return a!=null&&b!=null&&a.host().equals(b.host())&&a.port()==b.port()&&a.scheme().equals(b.scheme());
    }
    class Pane {
        final Item item;
        Item parent; boolean recorded;
        final String ep;
        final Portal source=portal;
        final FrameLayout frame=new FrameLayout(Playback.this);
        final PlayerView surface=new PlayerView(Playback.this);
        final TextView badge=label("",15,TEXT,true), error=label("",14,TEXT,false);
        ExoPlayer player;
        int tries,version;
        boolean failed,paused;
        void applyFit(boolean fullSize){
            surface.setResizeMode(fullSize&&videoZoom()?
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM:AspectRatioFrameLayout.RESIZE_MODE_FIT);
        }
        Pane(Item i,String episode){
            item=i;parent=i;ep=episode;
            frame.setBackgroundColor(0xff000000);
            surface.setShutterBackgroundColor(0xff000000);
            surface.setUseController(false);surface.setFocusable(false);
            frame.addView(surface,MATCH,MATCH);
            badge.setPadding(d(11),0,d(11),0);
            FrameLayout.LayoutParams b=new FrameLayout.LayoutParams(WRAP,d(32),Gravity.BOTTOM|Gravity.START);
            b.leftMargin=d(12);b.bottomMargin=d(12);frame.addView(badge,b);
            error.setGravity(Gravity.CENTER);error.setSingleLine(false);error.setPadding(d(12),0,d(12),0);
            frame.addView(error,MATCH,MATCH);video.addView(frame);
        }
        String resumeKey(){return scope+"position."+item.key()+"."+ep;}
        void save(){
            if(player!=null&&!item.live()&&player.getDuration()>0)
                History.save(pref,scope,parent,item,ep,player.getDuration()-player.getCurrentPosition()<3000?0:player.getCurrentPosition(),player.getDuration());
        }
        void dispose(){
            version++;save();
            if(player!=null){surface.setPlayer(null);player.release();player=null;}
        }
        void start(){
            dispose();int seq=version;
            failed=false;error.setText("Opening  •  "+item.name);
            pool.execute(()->{
                try{
                    String url=source.resolve(item,ep);
                    ui.post(()->{if(seq==version&&front)prepare(seq,url);});
                }catch(Exception e){ui.post(()->{if(seq==version)failure();});}
            });
        }
        void prepare(int seq,String url){
            try{
                DefaultRenderersFactory rf=new DefaultRenderersFactory(Playback.this).setEnableDecoderFallback(true);
                DefaultLoadControl buffers=new DefaultLoadControl.Builder()
                    .setBufferDurationsMs(2500,panes.size()>1?6500:20000,900,1500)
                    .setTargetBufferBytes(panes.size()>1?5*1024*1024:14*1024*1024).build();
                player=new ExoPlayer.Builder(Playback.this,rf).setLoadControl(buffers).build();
                if(panes.size()>1)player.setTrackSelectionParameters(player.getTrackSelectionParameters()
                    .buildUpon().setMaxVideoSize(1280,720).setMaxVideoBitrate(3000000).build());
                surface.setPlayer(player);
                player.setVolume(panes.indexOf(this)==focus?1:0);
                player.addListener(new Player.Listener(){
                    @Override public void onPlayerError(PlaybackException e){if(seq==version)failure();}
                    @Override public void onPlaybackStateChanged(int state){
                        if(seq!=version)return;
                        if(state==Player.STATE_READY){
                            error.setText("");
                            if(item.live()&&panes.size()==1&&!recorded){
                                recorded=true;
                                pref.edit().putString(scope+"last",item.id).apply();
                                History.save(pref,scope,item,item,"",0,0);
                            }
                            ui.postDelayed(()->{if(seq==version)tries=0;},30000);
                        }
                        if(state==Player.STATE_ENDED){
                            if(item.live())failure();
                            else save();
                        }
                        if(controls!=null)controls.changed();
                    }
                });
                {
                    // Inject the portal session only for same-origin media requests, never on CDN hops.
                    okhttp3.OkHttpClient media=new okhttp3.OkHttpClient.Builder()
                        .addNetworkInterceptor(chain->{
                            okhttp3.Request request=chain.request();
                            if(same(request.url(),HttpUrl.parse(source.endpoint))){
                                Map<String,String> h=source.headers(item.type,"play");
                                okhttp3.Request.Builder r=request.newBuilder();
                                for(String k:new String[]{"Cookie","Authorization","Referer","X-User-Agent"})
                                    if(h.containsKey(k))r.header(k,h.get(k));
                                request=r.build();
                            }
                            return chain.proceed(request);
                        }).build();
                    DataSource.Factory data=new androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(media)
                        .setUserAgent(StalkerIdentity.STALKER_MAG_USER_AGENT);
                    MediaItem.Builder spec=new MediaItem.Builder().setUri(url);
                    if(url.toLowerCase(Locale.ROOT).contains("m3u8"))spec.setMimeType(MimeTypes.APPLICATION_M3U8);
                    player.setMediaSource(new DefaultMediaSourceFactory(data).createMediaSource(spec.build()));
                }
                if(!item.live())player.seekTo(pref.getLong(resumeKey(),0));

                player.prepare();player.setPlayWhenReady(!paused);
            }catch(RuntimeException e){failure();}
        }
        void failure(){
            dispose();int seq=version;
            if(MixPolicy.retry(pref.getBoolean("retry",true),++tries)){
                error.setText("Reconnecting  •  "+tries+" / 2");
                ui.postDelayed(()->{if(seq==version&&front)start();},1400L*tries);
            }else{
                failed=true;error.setText(panes.size()==1?"Stream unavailable    •    OK to retry    •    Back to exit":
                    "Feed unavailable   •   OK to retry\nCheck stream limit or try two screens");
            }
            if(controls!=null)controls.changed();
        }
    }
    void cancelJump(){
        if(jump!=null)ui.removeCallbacks(jump);
        digits="";jump=null;
    }
    void release(){
        cancelJump();
        if(controls!=null){controls.dismiss();controls=null;}
        for(Pane p:panes)p.dispose();
        panes.clear();video.removeAllViews();focus=0;expanded=false;digits="";
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    void play(Item i,String ep){play(i,ep,i);}
    void play(Item i,String ep,Item parent){
        if(!panes.isEmpty()&&panes.get(0).item.live()&&!panes.get(0).item.key().equals(i.key()))previous=panes.get(0).item;
        release();Pane pane=new Pane(i,ep);pane.parent=parent;panes.add(pane);begin();
    }
    void mix(List<Item> items){
        release();for(Item i:items)panes.add(new Pane(i,""));begin();
    }
    void begin(){
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        watching();if(front)for(Pane p:panes)p.start();
    }
    boolean full;
    @Override void clear(Runnable b){
        if(controls!=null){controls.dismiss();controls=null;}
        if(hideControls!=null)ui.removeCallbacks(hideControls);
        hideControls=null;cancelJump();
        layer.setOnClickListener(null);layer.setClickable(false);layer.setOnTouchListener(null);
        layer.setOnLongClickListener(null);layer.setLongClickable(false);
        layer.setFocusableInTouchMode(false);layer.setFocusable(false);
        layer.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        layer.setContentDescription(null);
        for(Pane p:panes)p.badge.setVisibility(View.GONE);
        super.clear(b);full=false;
    }
    // Each key and its caption share one touch target. Remote input stays at
    // Activity level so the legend cannot take focus away from a game.
    private void gridKey(LinearLayout legend,String key,String caption,Runnable run){
        LinearLayout pair=new LinearLayout(this);
        pair.setGravity(Gravity.CENTER_VERTICAL);pair.setBaselineAligned(false);
        pair.setPadding(d(11),0,d(11),0);
        TextView cap=label(key,12,TEXT,true);
        cap.setGravity(Gravity.CENTER);cap.setPadding(d(7),0,d(7),0);
        android.graphics.drawable.GradientDrawable bg=shape(0xff303035,4,0);
        bg.setStroke(Math.max(1,d(1)),0xff57575e);cap.setBackground(bg);
        pair.addView(cap,WRAP,d(23));
        TextView action=label(caption,14,TEXT,false);
        action.setPadding(d(7),0,0,0);pair.addView(action,WRAP,MATCH);
        pair.setContentDescription(caption);
        int mark=page;
        pair.setOnClickListener(v->{if(page==mark&&full&&panes.size()>1)run.run();});
        pair.setFocusable(false);
        legend.addView(pair,WRAP,MATCH);
    }
    private View gridLegend(Pane selected){
        LinearLayout strip=new LinearLayout(this);
        strip.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        strip.setBaselineAligned(false);
        strip.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        strip.setPadding(d(4),0,d(4),0);
        strip.setBackground(shape(0xe6131316,10,0));
        gridKey(strip,"Arrows","Audio",()->{focus=(focus+1)%panes.size();watching();});
        if(!expanded||selected.failed)
            gridKey(strip,"OK",selected.failed?"Retry":"Expand",()->press(KeyEvent.KEYCODE_DPAD_CENTER));
        gridKey(strip,"Menu","Edit mix",this::mixer);
        gridKey(strip,"Back",expanded?"Grid":"Close",this::onBackPressed);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(WRAP,d(46),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin=d(16);layer.addView(strip,lp);
        return strip;
    }
    void watching(){
        if(panes.isEmpty()){home();return;}
        clear(()->{
            if(controls!=null&&controls.cancelPreview())return;
            if(expanded){expanded=false;watching();}else leavePlayback();
        });
        full=true;redraw=this::watching;
        int n=panes.size();
        boolean multi=n>1,small=multi&&!expanded;
        for(int i=0;i<n;i++){
            Pane p=panes.get(i);boolean active=i==focus;
            Grid.Rect bounds=Grid.pane(small?i:0,small?n:1,windowWidth,windowHeight);
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(bounds.w,bounds.h);
            lp.leftMargin=bounds.x;lp.topMargin=bounds.y;
            p.frame.setLayoutParams(lp);p.frame.setVisibility(expanded&&!active?View.GONE:View.VISIBLE);
            p.frame.setForeground(small&&active?shape(0,0,MINT):null);
            p.applyFit(!small);
            if(p.player!=null)p.player.setVolume(active?1:0);
            p.badge.setMaxWidth(small?bounds.w-d(30):dx(312));
            p.badge.setText((small&&active?"◉   ":"")+p.item.name);
            p.badge.setBackground(shape(active?MINT:CARD,7,0));p.badge.setTextColor(active?INK:TEXT);
            FrameLayout.LayoutParams badge=(FrameLayout.LayoutParams)p.badge.getLayoutParams();
            badge.gravity=Gravity.START|Gravity.TOP;
            badge.leftMargin=d(small?12:20);badge.topMargin=d(12);badge.bottomMargin=d(18);
            p.badge.setLayoutParams(badge);p.badge.setVisibility(View.VISIBLE);
        }
        Pane selected=panes.get(focus);
        final int mark=page;
        if(!multi){
            selected.badge.setVisibility(View.GONE);
            controls=new PlaybackOverlay(this,selected);
            layer.addView(controls,MATCH,MATCH);
            controls.reveal();
            // Keep one persistent remote target even when the timeline fades out.
            // Otherwise Android can spend the first D-pad press after a tap
            // moving focus to the play icon before dispatchKeyEvent sees it.
            layer.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            layer.setFocusableInTouchMode(true);
            layer.requestFocus();
            layer.setContentDescription("Show or hide playback controls");
            layer.setOnClickListener(v->{
                if(!full||page!=mark||controls==null)return;
                if(controls.getVisibility()!=View.VISIBLE)controls.reveal();
                else if(selected.failed)press(KeyEvent.KEYCODE_DPAD_CENTER);
                else if(!selected.paused)controls.dismiss();
            });
            return;
        }
        View legend=gridLegend(selected);
        TextView fit=small?null:button(videoZoom()?"Fill (crop)":"Fit",816,vh()-62,122,46,()->{
            toggleVideoFit();watching();
        });
        if(fit!=null){
            fit.setFocusable(false);
            fit.setContentDescription(videoZoom()?"Show the full picture":"Fill screen and crop edges");
        }
        // The unadorned picture is also operable on a touchscreen. Remote keys
        // still pass through the Activity's dispatcher.
        final int[] tapped={focus};
        layer.setOnTouchListener((v,e)->{
            if(small&&e.getActionMasked()==MotionEvent.ACTION_DOWN){
                for(int i=0;i<n;i++)if(Grid.pane(i,n,windowWidth,windowHeight).contains(e.getX(),e.getY()))tapped[0]=i;
            }
            return false;
        });
        layer.setContentDescription((small?"Select audio or expand channel":"Return to grid")+
            ". Hold for controls");
        layer.setOnLongClickListener(v->{
            if(full&&page==mark)watching();
            return true;
        });
        layer.setOnClickListener(v->{
            if(!full||page!=mark)return;
            if(small&&focus!=tapped[0]){focus=tapped[0];watching();}
            else press(KeyEvent.KEYCODE_DPAD_CENTER);
        });
        layer.setFocusable(false);
        hideControls=()->{
            if(page!=mark)return;
            legend.setVisibility(View.GONE);
            if(fit!=null)fit.setVisibility(View.GONE);
            for(Pane p:panes)p.badge.setVisibility(View.GONE);
        };
        if(!selected.paused)ui.postDelayed(hideControls,3200);
    }
    void press(int k){
        if(panes.isEmpty())return;
        Pane p=panes.get(focus);
        boolean ok=k==23||k==66;
        if(p.failed&&ok){p.tries=0;p.start();if(controls!=null)controls.reveal();else watching();return;}
        if(panes.size()>1){
            if(ok)expanded=!expanded;
            else if(k==82){mixer();return;}
            else if(k>=19&&k<=22)focus=Grid.move(focus,k,panes.size(),Grid.stacked(windowWidth,windowHeight));
            watching();return;
        }
        if(p.paused&&k==KeyEvent.KEYCODE_DPAD_DOWN){if(controls!=null)controls.reveal();return;}
        if((p.paused&&k==KeyEvent.KEYCODE_DPAD_UP)||(k==KeyEvent.KEYCODE_MENU&&(!p.item.live()||p.paused))){
            toggleVideoFit();watching();return;
        }
        if(k==85||k==126||k==127||((!p.item.live()||p.paused)&&ok)){
            if(p.player!=null){
                if(controls!=null)controls.cancelPreview();
                boolean finished=p.player.getPlaybackState()==Player.STATE_ENDED;
                if(finished&&k!=127)p.player.seekTo(0);
                p.paused=k==127||(!finished&&k!=126&&p.player.getPlayWhenReady());
                p.player.setPlayWhenReady(!p.paused);
                if(controls!=null)controls.reveal();
            }
            return;
        }
        if(!p.item.live()){
            if(controls!=null&&(k==19||k==20))controls.reveal();
            return;
        }
        if(ok)switcher();
        else if(k==19||k==20||k==166||k==167){
            List<Item> order=channelOrder();
            int size=order.size();
            if(size==0){say("No channels in this group");return;}
            int pos=-1;
            for(int i=0;i<size;i++)if(order.get(i).key().equals(p.item.key())){pos=i;break;}
            int step=k==19||k==166?1:-1;
            if(pos<0&&step<0)pos=0;
            play(order.get((pos+step+size)%size),"");
        }else if(k==21&&previous!=null)play(previous,"");
        else if(k==22)openGuide(p.item);
        else if(k==82)star(p.item);
        else if(k>=7&&k<=16){
            if(hideControls!=null)ui.removeCallbacks(hideControls);
            digits+=k-7;p.badge.setText(digits);p.badge.setVisibility(View.VISIBLE);
            if(jump!=null)ui.removeCallbacks(jump);
            jump=()->{String num=digits;digits="";if(!full||!panes.contains(p))return;
                for(Item item:channels)if(item.num.equals(num)){play(item,"");return;}watching();};
            ui.postDelayed(jump,900);
        }
    }
    @Override protected void onStop(){
        front=false;cancelJump();
        if(controls!=null){controls.cancelPreview();controls.dismiss();}
        for(Pane p:panes)p.dispose();
        super.onStop();
    }
    @Override protected void onStart(){super.onStart();if(!front){front=true;for(Pane p:panes)p.start();if(controls!=null)controls.reveal();}}
    @Override protected void onDestroy(){release();if(portal!=null)portal.close();super.onDestroy();}
}
