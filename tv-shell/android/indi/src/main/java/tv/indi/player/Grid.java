package tv.indi.player;
final class Grid {
    static int move(int i,int key,int n){
        if(key==21)return i&~1;
        if(key==22)return Math.min(n-1,i|1);
        if(key==19)return i%2;
        if(key==20&&n==4)return i%2+2;
        return i;
    }
}
