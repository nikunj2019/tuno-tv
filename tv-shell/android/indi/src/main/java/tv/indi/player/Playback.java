package tv.indi.player;


import android.widget.*;
import android.view.*;
import androidx.media3.common.*;
import androidx.media3.datasource.*;
import androidx.media3.exoplayer.*;
import androidx.media3.exoplayer.source.*;
import androidx.media3.ui.PlayerView;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;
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
    List<Item> channelOrder(){return channels;}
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
    boolean oneStream;
    int playingSlot;
    boolean useOne(int count){
        int max=portal.streamLimit;
        return MixPolicy.useOne(max,count,pref.getBoolean(scope+"mix.one",max==0));
    }
    boolean active(Pane p){
        int index=panes.indexOf(p);
        return index>=0&&MixPolicy.eligible(oneStream,playingSlot,index);
    }
    void launchPlayers(){
        // An explicit denial changes the preferred mode even if the last
        // presentation was multi-live. Reconcile before resuming any sockets.
        if(panes.size()>1&&!oneStream&&useOne(panes.size())){
            oneStream=true;
            int keep=focus;
            if(panes.get(keep).failed){
                for(int i=0;i<panes.size();i++)if(!panes.get(i).failed){keep=i;break;}
            }
            playingSlot=focus=keep;
            expanded=false;
            if(full)watching();
        }
        for(int j=0;j<panes.size();j++){
            Pane p=panes.get(j);
            if(!active(p)||p.failed)continue;
            p.schedule(oneStream?0:j*450);
        }
    }
    void switchOnly(int target){
        // Release the active decoder and network connection before requesting
        // another link. Browsing with arrows never opens background streams.
        oneStream=true;
        playingSlot=focus=target;
        expanded=false;
        for(Pane p:panes)if(!active(p)){p.dispose();p.failed=false;p.tries=0;}
        Pane selected=panes.get(target);
        if(selected.player==null){selected.dispose();selected.failed=false;selected.tries=0;selected.schedule(500);}
        watching();
    }
    class Pane {
        final Item item;
        final String ep;
        final Portal source=portal;
        final FrameLayout frame=new FrameLayout(Playback.this);
        final PlayerView surface=new PlayerView(Playback.this);
        final TextView badge=label("",15,TEXT,true), error=label("",14,TEXT,false);
        ExoPlayer player;
        int tries,version;
        boolean failed,paused;
        java.util.concurrent.Future<?> pendingLink;
        final Runnable stable=()->{if(player!=null&&player.isPlaying())tries=0;};
        final TextView standby=label("",17,TEXT,true);
        void present(boolean live,boolean selected){
            surface.setVisibility(live?View.VISIBLE:View.GONE);
            error.setVisibility(live?View.VISIBLE:View.GONE);
            standby.setVisibility(live?View.GONE:View.VISIBLE);
            if(!live){
                standby.setBackground(shape(selected?0xff163e43:0xff0e1929,0,0));
                standby.setText(item.name+"\n"+(item.now.isEmpty()?item.group:item.now)+"\n\n"+(selected?"OK    Switch here":"Standby"));
            }
        }
        void schedule(int delay){
            final int seq=version;
            error.setText("Opening  •  "+item.name);
            if(delay==0)start();
            else ui.postDelayed(()->{if(front&&seq==version&&active(this))start();},delay);
        }
        void applyFit(boolean fullSize){
            surface.setResizeMode(fullSize&&videoZoom()?
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM:AspectRatioFrameLayout.RESIZE_MODE_FIT);
        }
        Pane(Item i,String episode){
            item=i;ep=episode;
            frame.setBackgroundColor(0xff000000);
            surface.setShutterBackgroundColor(0xff000000);
            surface.setUseController(false);surface.setFocusable(false);
            frame.addView(surface,MATCH,MATCH);
            badge.setPadding(d(11),0,d(11),0);
            FrameLayout.LayoutParams b=new FrameLayout.LayoutParams(WRAP,d(32),Gravity.BOTTOM|Gravity.START);
            b.leftMargin=d(12);b.bottomMargin=d(12);frame.addView(badge,b);
            error.setGravity(Gravity.CENTER);error.setSingleLine(false);error.setPadding(d(12),0,d(12),0);
            frame.addView(error,MATCH,MATCH);
            standby.setSingleLine(false);standby.setMaxLines(5);standby.setGravity(Gravity.CENTER);
            standby.setPadding(d(20),d(25),d(20),d(18));standby.setVisibility(View.GONE);
            frame.addView(standby,MATCH,MATCH);badge.bringToFront();video.addView(frame);
        }
        String resumeKey(){return scope+"position."+item.key()+"."+ep;}
        void save(){
            if(player!=null&&!item.live()&&player.getDuration()>0)
                pref.edit().putLong(resumeKey(),player.getDuration()-player.getCurrentPosition()<3000?0:player.getCurrentPosition()).apply();
        }
        void dispose(){
            version++;ui.removeCallbacks(stable);
            if(pendingLink!=null){pendingLink.cancel(true);pendingLink=null;}
            save();
            if(player!=null){surface.setPlayer(null);player.release();player=null;}
        }
        void start(){
            if(!front||!active(this))return;
            dispose();int seq=version;
            failed=false;error.setText("Opening  •  "+item.name);
            pendingLink=pool.submit(()->{
                try{
                    String url=source.resolve(item,ep);
                    ui.post(()->{if(seq==version&&front&&active(this))prepare(seq,url);});
                }catch(Exception e){ui.post(()->{if(seq==version)failure(e);});}
            });
        }
        void prepare(int seq,String url){
            try{
                DefaultRenderersFactory rf=new DefaultRenderersFactory(Playback.this).setEnableDecoderFallback(true);
                DefaultLoadControl buffers=new DefaultLoadControl.Builder()
                    .setBufferDurationsMs(2500,panes.size()>1&&!oneStream?6500:20000,900,1500)
                    .setTargetBufferBytes(panes.size()>1&&!oneStream?5*1024*1024:14*1024*1024).build();
                player=new ExoPlayer.Builder(Playback.this,rf).setLoadControl(buffers).build();
                if(panes.size()>1&&!oneStream)player.setTrackSelectionParameters(player.getTrackSelectionParameters()
                    .buildUpon().setMaxVideoSize(1280,720).setMaxVideoBitrate(3000000).build());
                surface.setPlayer(player);
                player.setVolume(panes.indexOf(this)==(oneStream?playingSlot:focus)?1:0);
                player.addListener(new Player.Listener(){
                    @Override public void onPlayerError(PlaybackException e){if(seq==version)failure(e);}
                    @Override public void onIsPlayingChanged(boolean running){
                        if(seq!=version)return;
                        ui.removeCallbacks(stable);
                        if(running)ui.postDelayed(stable,30000);
                    }
                    @Override public void onPlaybackStateChanged(int state){
                        if(seq!=version)return;
                        if(state==Player.STATE_READY){
                            error.setText("");
                            if(item.live()&&panes.size()==1)pref.edit().putString(scope+"last",item.id).apply();
                        }
                        if(state==Player.STATE_ENDED){
                            if(item.live())failure(null);
                            else{save();error.setText("Finished    •    Back to browse");}
                        }
                    }
                });
                {
                    // Inject the portal session only for same-origin media requests, never on CDN hops.
                    okhttp3.OkHttpClient media=new okhttp3.OkHttpClient.Builder().retryOnConnectionFailure(panes.size()==1&&pref.getBoolean("retry",true))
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
                    DefaultMediaSourceFactory factory=new DefaultMediaSourceFactory(data);
                    // Avoid one retry loop in the source and a second in the UI.
                    if(panes.size()>1||!pref.getBoolean("retry",true)){
                        factory.setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy(){
                            @Override public long getRetryDelayMsFor(LoadErrorHandlingPolicy.LoadErrorInfo info){return C.TIME_UNSET;}
                            @Override public LoadErrorHandlingPolicy.FallbackSelection getFallbackSelectionFor(
                                LoadErrorHandlingPolicy.FallbackOptions options,LoadErrorHandlingPolicy.LoadErrorInfo info){return null;}
                        });
                    }
                    player.setMediaSource(factory.createMediaSource(spec.build()));
                }
                if(!item.live())player.seekTo(pref.getLong(resumeKey(),0));

                player.prepare();player.setPlayWhenReady(!paused);
            }catch(RuntimeException e){if(seq==version)failure(e);}
        }
        void failure(Throwable reason){
            int status=0;
            boolean limited=false;
            for(Throwable cause=reason;cause!=null;cause=cause.getCause()){
                if(cause instanceof Portal.StreamLimit)limited=true;
                if(cause instanceof Portal.Status)status=((Portal.Status)cause).code;
                if(cause instanceof HttpDataSource.InvalidResponseCodeException)
                    status=((HttpDataSource.InvalidResponseCodeException)cause).responseCode;
                if(cause.getCause()==cause)break;
            }
            int code=reason instanceof PlaybackException?((PlaybackException)reason).errorCode:0;
            limited|=code==PlaybackException.ERROR_CODE_CONCURRENT_STREAM_LIMIT;
            boolean temporary=false;
            String label;
            if(limited)label="Provider reported a stream limit";
            else if(status!=0){label=MixPolicy.httpText(status);temporary=MixPolicy.retryHttp(status);}
            else if(reason instanceof Portal.Expired)label="Portal authorization failed";
            else if(reason instanceof Portal.Problem||reason instanceof Portal.InvalidReply)label="Portal did not supply a usable stream link";
            else if(code>=4000&&code<5000)label="Video decoder unavailable or unsupported  •  "+code;
            else if(code>=5000&&code<6000)label="Audio playback failed  •  "+code;
            else if(code>=3000&&code<4000)label="Unsupported or damaged stream  •  "+code;
            else if(code>=6000&&code<7000)label="Protected stream error  •  "+code;
            else if(reason==null){label="Live feed ended";temporary=true;}
            else if(code==PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT||code==PlaybackException.ERROR_CODE_TIMEOUT||reason instanceof java.net.SocketTimeoutException){label="Stream timed out";temporary=true;}
            else if(code==PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED||code==PlaybackException.ERROR_CODE_IO_UNSPECIFIED||code==PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW||code==0&&reason instanceof java.io.IOException){
                label="Connection interrupted";temporary=true;
            }else label=code==0?"Could not open this feed":"Playback error  •  "+code;
            dispose();int seq=version;
            boolean grid=panes.size()>1;
            if(MixPolicy.retry(grid,pref.getBoolean("retry",true),temporary,tries)){
                tries++;
                error.setText(label+"\nReconnecting  •  "+tries+" / 2");
                ui.postDelayed(()->{if(seq==version&&front&&active(this))start();},1800L*tries);
            }else{
                failed=true;
                error.setText(label+"\n"+(grid&&!oneStream?"Play/Pause  •  One stream      Menu  •  Edit mix":
                    "OK  •  Retry      Back  •  Return"));
                if(limited&&grid&&!oneStream){
                    pref.edit().putBoolean(scope+"mix.one",true).apply();
                    for(Pane other:panes)if(other!=this&&!other.failed&&other.player==null){
                        other.dispose();other.failed=true;other.error.setText("Start canceled  •  Provider stream limit\nPlay/Pause  •  One stream");
                    }
                }
            }
        }
    }
    void cancelJump(){
        if(jump!=null)ui.removeCallbacks(jump);
        digits="";jump=null;
    }
    void release(){
        cancelJump();
        for(Pane p:panes)p.dispose();
        panes.clear();video.removeAllViews();oneStream=false;playingSlot=0;focus=0;expanded=false;digits="";
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    void play(Item i,String ep){
        if(!panes.isEmpty()&&panes.get(0).item.live()&&!panes.get(0).item.key().equals(i.key()))previous=panes.get(0).item;
        release();panes.add(new Pane(i,ep));begin();
    }
    void mix(List<Item> items){
        release();oneStream=useOne(items.size());for(Item i:items)panes.add(new Pane(i,""));begin();
    }
    void begin(){
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        watching();if(front)launchPlayers();
    }
    boolean full;
    @Override void clear(Runnable b){
        if(hideControls!=null)ui.removeCallbacks(hideControls);
        hideControls=null;cancelJump();
        layer.setOnClickListener(null);layer.setClickable(false);layer.setOnTouchListener(null);
        layer.setContentDescription(null);
        for(Pane p:panes)p.badge.setVisibility(View.GONE);
        super.clear(b);full=false;
    }
    void watching(){
        if(panes.isEmpty()){home();return;}
        clear(()->{if(expanded){expanded=false;watching();}else leavePlayback();});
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
            p.present(active(p),active);
            if(p.player!=null)p.player.setVolume((oneStream?i==playingSlot:active)?1:0);
            p.badge.setMaxWidth(small?bounds.w-d(30):dx(312));
            p.badge.setText((oneStream&&small?(i==playingSlot?(p.failed?"":"LIVE   "):""):small&&active?"◉   ":"")+p.item.name);
            p.badge.setBackground(shape(active?MINT:CARD,7,0));p.badge.setTextColor(active?INK:TEXT);
            FrameLayout.LayoutParams badge=(FrameLayout.LayoutParams)p.badge.getLayoutParams();
            badge.gravity=Gravity.START|Gravity.TOP;
            badge.leftMargin=d(small?12:20);badge.topMargin=d(12);badge.bottomMargin=d(18);
            p.badge.setLayoutParams(badge);p.badge.setVisibility(active(p)?View.VISIBLE:View.GONE);
        }
        Pane selected=panes.get(focus);
        final int mark=page;
        String actions=oneStream?(expanded?"OK   Grid      Menu   Edit mix":focus==playingSlot?"Arrows   Select      OK   Expand      Menu   Edit mix":"Arrows   Select      OK   Switch      Menu   Edit mix"):
            multi?"Arrows   Audio      OK   "+(expanded?"Grid":"Expand")+"      Menu   Layout":
            selected.item.live()?"OK   Channels      Hold OK   Search      →   Guide":"OK   "+(selected.paused?"Play":"Pause")+"      ←  →   Seek      Back   Close";
        int x=small?225:341,w=small?510:462,y=vh()>635?vh()-52:small?vh()/2-18:12;
        TextView t=text(actions,x,y,w,36,14,TEXT,true);
        t.setGravity(Gravity.CENTER);t.setBackground(shape(0xe60b1421,10,0));
        TextView fit=small?null:button(videoZoom()?"Fill (crop)":"Fit",816,y,122,36,()->{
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
        layer.setContentDescription(small?"Select audio or expand channel":
            multi?"Return to grid":selected.item.live()?"Browse channels":"Play or pause");
        layer.setOnClickListener(v->{
            if(!full||page!=mark)return;
            if(small&&focus!=tapped[0]){focus=tapped[0];watching();}
            else press(KeyEvent.KEYCODE_DPAD_CENTER);
        });
        layer.setFocusable(false);
        hideControls=()->{
            if(page!=mark)return;
            t.setVisibility(View.GONE);
            if(fit!=null)fit.setVisibility(View.GONE);
            for(Pane p:panes)p.badge.setVisibility(View.GONE);
        };
        if(!selected.paused)ui.postDelayed(hideControls,2600);
    }
    void press(int k){
        if(panes.isEmpty())return;
        Pane p=panes.get(focus);
        boolean ok=k==23||k==66;
        if(oneStream&&ok&&playingSlot!=focus){switchOnly(focus);return;}
        if(p.failed&&ok){p.tries=0;p.start();return;}
        if(panes.size()>1){
            if(ok)expanded=!expanded;
            else if(k==82){mixer();return;}
            else if(k==85&&!oneStream){
                pref.edit().putBoolean(scope+"mix.one",true).apply();
                switchOnly(focus);return;
            }else if(k>=19&&k<=22){
                if(oneStream)expanded=false;
                focus=Grid.move(focus,k,panes.size(),Grid.stacked(windowWidth,windowHeight));
            }
            watching();return;
        }
        if(k==85||k==126||k==127||(!p.item.live()&&ok)){
            if(p.player!=null){
                p.paused=k==127||(k!=126&&p.player.getPlayWhenReady());
                p.player.setPlayWhenReady(!p.paused);
                watching();p.badge.setText((p.paused?"Paused":"Playing")+"    •    "+p.player.getCurrentPosition()/1000+"s");
            }
            return;
        }
        if(!p.item.live()){
            if((k==21||k==22)&&p.player!=null){p.player.seekTo(Math.max(0,p.player.getCurrentPosition()+(k==21?-10000:10000)));watching();}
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
        for(Pane p:panes)p.dispose();
        super.onStop();
    }
    @Override protected void onStart(){super.onStart();if(!front){front=true;launchPlayers();}}
    @Override protected void onDestroy(){release();if(portal!=null)portal.close();super.onDestroy();}
}
