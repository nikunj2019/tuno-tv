package tv.indi.player;

/** Pure geometry, in pixels except for the 960-unit interface coordinate system. */
final class Grid {
    static int logicalHeight(int width,int height){
        if(width<=0||height<=0)return 540;
        return Math.max(540,Math.round(960f*height/width));
    }
    static boolean stacked(int width,int height){
        // The split that gives two 16:9 feeds the greatest uncropped area.
        return 9L*width<16L*height;
    }
    static final class Rect {
        final int x,y,w,h;
        Rect(int x,int y,int w,int h){this.x=x;this.y=y;this.w=w;this.h=h;}
        boolean contains(float px,float py){return px>=x&&py>=y&&px<x+w&&py<y+h;}
    }
    static Rect pane(int index,int count,int width,int height){
        int cols=(count==1||(count==2&&stacked(width,height)))?1:2;
        int rows=count/cols;
        int col=index%cols,row=index/cols;
        int x=width*col/cols,y=height*row/rows;
        // Divide edges rather than rounding sizes so odd resolutions leave no seam.
        return new Rect(x,y,width*(col+1)/cols-x,height*(row+1)/rows-y);
    }
    static int move(int i,int key,int n){return move(i,key,n,false);}
    static int move(int i,int key,int n,boolean stacked){
        if(n==2&&stacked&&(key==19||key==20))return key==19?0:1;
        if(key==21)return i&~1;
        if(key==22)return Math.min(n-1,i|1);
        if(key==19)return i%2;
        if(key==20&&n==4)return i%2+2;
        return i;
    }
}
