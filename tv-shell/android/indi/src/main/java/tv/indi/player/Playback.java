package tv.indi.player;

import android.net.Uri;
import android.widget.*;
import android.view.*;
import androidx.media3.common.*;
import androidx.media3.datasource.*;
import androidx.media3.exoplayer.*;
import androidx.media3.exoplayer.source.*;
import androidx.media3.ui.PlayerView;
import java.util.*;
import okhttp3.HttpUrl;
import static tv.indi.player.Portal.*;
import org.tvshell.iptvnator.backend.StalkerIdentity;

abstract class Playback extends Tv {
    Portal portal;
    boolean demo,expanded,front=true;
    int focus=0;
    String scope="demo.";
    final List<Item> channels=new ArrayList<>();
    final ArrayList<Pane> panes=new ArrayList<>();
    Item previous;
    String digits="";
    Runnable jump;
    abstract void home();
    abstract void switcher();
    abstract void search(Runnable back);
    abstract void mixer();
    abstract void star(Item i);
    abstract void openGuide(Item i);
    static boolean same(HttpUrl a,HttpUrl b){
        return a!=null&&b!=null&&a.host().equals(b.host())&&a.port()==b.port()&&a.scheme().equals(b.scheme());
    }
    int clip(Item i){
        switch(i.id){
            case "301":return R.raw.sport0;
            case "302":return R.raw.sport1;
            case "303":return R.raw.sport2;
            case "304":return R.raw.sport3;
            default:return R.raw.demo;
        }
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
        boolean failed;
        Pane(Item i,String episode){
            item=i;ep=episode;
            frame.setBackgroundColor(INK);
            surface.setUseController(false);surface.setFocusable(false);
            frame.addView(surface,MATCH,MATCH);
            badge.setPadding(d(11),0,d(11),0);
            FrameLayout.LayoutParams b=new FrameLayout.LayoutParams(WRAP,d(32),Gravity.BOTTOM|Gravity.START);
            b.leftMargin=d(12);b.bottomMargin=d(12);frame.addView(badge,b);
            error.setGravity(Gravity.CENTER);error.setSingleLine(false);
            frame.addView(error,MATCH,MATCH);video.addView(frame);
        }
        String resumeKey(){return scope+"position."+item.key()+"."+ep;}
        void save(){
            if(player!=null&&!item.live()&&player.getDuration()>0)
                pref.edit().putLong(resumeKey(),player.getDuration()-player.getCurrentPosition()<3000?0:player.getCurrentPosition()).apply();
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
                    String url=source==null?"android.resource://"+getPackageName()+"/"+clip(item):source.resolve(item,ep);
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
                            if(item.live()&&panes.size()==1)pref.edit().putString(scope+"last",item.id).apply();
                            ui.postDelayed(()->{if(seq==version)tries=0;},30000);
                        }
                        if(state==Player.STATE_ENDED){
                            if(item.live())failure();
                            else{save();error.setText("Finished    •    Back to browse");}
                        }
                    }
                });
                if(source==null){
                    player.setMediaItem(MediaItem.fromUri(Uri.parse(url)));
                    player.setRepeatMode(Player.REPEAT_MODE_ONE);
                }else{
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
                else if(source==null)player.seekTo(1500L*panes.indexOf(this));
                player.prepare();player.play();
            }catch(RuntimeException e){failure();}
        }
        void failure(){
            dispose();int seq=version;
            if(++tries<=2&&pref.getBoolean("retry",true)){
                error.setText("Reconnecting  •  "+tries+" / 2");
                ui.postDelayed(()->{if(seq==version&&front)start();},1400L*tries);
            }else{
                failed=true;error.setText(panes.size()==1?"Stream unavailable    •    OK to retry    •    Back to exit":
                    "Feed unavailable   •   OK to retry\nCheck stream limit or try two screens");
            }
        }
    }
    void release(){
        for(Pane p:panes)p.dispose();
        panes.clear();video.removeAllViews();focus=0;expanded=false;digits="";
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    void play(Item i,String ep){
        if(!panes.isEmpty()&&panes.get(0).item.live()&&panes.get(0).item!=i)previous=panes.get(0).item;
        release();panes.add(new Pane(i,ep));begin();
    }
    void mix(List<Item> items){
        release();for(Item i:items)panes.add(new Pane(i,""));begin();
    }
    void begin(){
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        watching();for(Pane p:panes)p.start();
    }
    boolean full;
    @Override void clear(Runnable b){super.clear(b);full=false;}
    void watching(){
        if(panes.isEmpty()){home();return;}
        clear(()->{if(expanded){expanded=false;watching();}else home();});full=true;
        int n=panes.size();boolean multi=n>1;
        for(int i=0;i<n;i++){
            Pane p=panes.get(i);boolean active=i==focus;
            boolean small=multi&&!expanded;
            int w=small?480:960,h=small?270:540;
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(d(w),d(h));
            if(small){lp.leftMargin=d((i%2)*480);lp.topMargin=d(n==2?135:(i/2)*270);}
            p.frame.setLayoutParams(lp);p.frame.setVisibility(expanded&&!active?View.GONE:View.VISIBLE);
            p.frame.setForeground(small&&active?shape(0,0,MINT):null);
            if(p.player!=null)p.player.setVolume(active?1:0);
            p.badge.setText((small&&active?"◉   ":"")+p.item.name+(demo?"    •    DEMO":""));
            p.badge.setBackground(shape(active?MINT:CARD,7,0));p.badge.setTextColor(active?INK:TEXT);
            p.badge.setVisibility(View.VISIBLE);
        }
        final int mark=page;
        TextView t=text(multi?"Arrows   Sound      OK   "+(expanded?"Grid":"Expand")+"      Menu   Layout":
            (panes.get(0).item.live()?"OK   Channels      Hold OK   Search      →   Guide":"OK   Pause / Play       ←  →   Seek       Back   Close"),245,multi&&!expanded&&n==4?252:446,470,36,14,TEXT,true);
        t.setGravity(Gravity.CENTER);t.setBackground(shape(0xde0b1421,16,0));
        ui.postDelayed(()->{if(page==mark){t.setVisibility(View.GONE);for(Pane p:panes)p.badge.setVisibility(View.GONE);}},3400);
    }
    void press(int k){
        Pane p=panes.get(focus);
        boolean ok=k==23||k==66;
        if(p.failed&&ok){p.tries=0;p.start();return;}
        if(panes.size()>1){
            if(ok)expanded=!expanded;
            else if(k==82){mixer();return;}
            else if(k>=19&&k<=22)focus=Grid.move(focus,k,panes.size());
            watching();return;
        }
        if(k==85||k==126||k==127||(!p.item.live()&&ok)){
            if(p.player!=null){if(k==127||(k!=126&&p.player.isPlaying()))p.player.pause();else p.player.play();
                watching();p.badge.setText((p.player.isPlaying()?"Playing":"Paused")+"    •    "+p.player.getCurrentPosition()/1000+"s");}
            return;
        }
        if(!p.item.live()){
            if((k==21||k==22)&&p.player!=null){p.player.seekTo(Math.max(0,p.player.getCurrentPosition()+(k==21?-10000:10000)));watching();}
            return;
        }
        if(ok)switcher();
        else if(k==19||k==20||k==166||k==167){
            int n=channels.size();play(channels.get((channels.indexOf(p.item)+(k==19||k==166?1:-1)+n)%n),"");
        }else if(k==21&&previous!=null)play(previous,"");
        else if(k==22)openGuide(p.item);
        else if(k==82)star(p.item);
        else if(k>=7&&k<=16){
            digits+=k-7;p.badge.setText(digits);p.badge.setVisibility(View.VISIBLE);
            if(jump!=null)ui.removeCallbacks(jump);
            jump=()->{String num=digits;digits="";if(!full||!panes.contains(p))return;
                for(Item item:channels)if(item.num.equals(num)){play(item,"");return;}watching();};
            ui.postDelayed(jump,900);
        }
    }
    @Override protected void onStop(){front=false;for(Pane p:panes)p.dispose();super.onStop();}
    @Override protected void onStart(){super.onStart();if(!front){front=true;for(Pane p:panes)p.start();}}
    @Override protected void onDestroy(){release();if(portal!=null)portal.close();super.onDestroy();}
}
