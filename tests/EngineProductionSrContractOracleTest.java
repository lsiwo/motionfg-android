package dev.lsiwo.motionfg;
import java.util.Arrays;
final class EngineProductionSrContractOracleTest {
 public static void main(String[] args){
  int w=5,h=3,ow=10,oh=6,n=ow*oh;
  byte[] low=new byte[w*h*4],current=new byte[n*4],history=new byte[n*4];
  float[] dx=new float[n],dy=new float[n],conf=new float[n];Arrays.fill(dx,2);Arrays.fill(conf,1);
  for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=4*(y*w+x);for(int c=0;c<3;c++)low[i+c]=(byte)(75+15*x+3*c);low[i+3]=(byte)255;}
  for(int y=0;y<oh;y++)for(int x=0;x<ow;x++){int i=4*(y*ow+x);for(int c=0;c<3;c++){current[i+c]=(byte)(75+15*(x/2)+3*c);history[i+c]=(byte)(75+15*Math.max(0,x/2-1)+3*c+(x%2==0?-15:15));}current[i+3]=history[i+3]=(byte)255;}
  var r=EngineProductionSrContractOracle.evaluate(w,h,low,current,history,dx,dy,conf,false,.08);
  if(r.acceptedBlocks!=12||r.changedChannels!=108)throw new AssertionError("translation counts: "+r.acceptedBlocks+" "+r.changedChannels);
  for(int y=0;y<oh;y++)for(int x=0;x<ow;x++)for(int c=0;c<3;c++){int i=4*(y*ow+x)+c,base=current[i]&255,actual=r.rgba[i]&255;if(x<2||x>=8){if(actual!=base)throw new AssertionError("border");}else if(!(x%2==0?actual<base:actual>base))throw new AssertionError("direction");}
  if(EngineProductionSrContractOracle.verify(r,current,r.rgba,w,h)!=0)throw new AssertionError("exact oracle");
  byte[] broken=r.rgba.clone();broken[32]++;expectFailure(()->EngineProductionSrContractOracle.verify(r,current,broken,w,h));
  byte[] wrong=r.rgba.clone();wrong[8]+=5;expectFailure(()->EngineProductionSrContractOracle.verify(r,current,wrong,w,h));
  for(int mode=0;mode<3;mode++){
   if(mode==2)Arrays.fill(conf,0);
   var f=EngineProductionSrContractOracle.evaluate(w,h,low,current,history,dx,dy,conf,mode==0,mode==1?0:.08);
   if(f.acceptedBlocks!=0||!Arrays.equals(f.rgba,current))throw new AssertionError("fallback "+mode);
  }
  byte[] black=new byte[low.length],white=new byte[low.length];Arrays.fill(white,(byte)255);
  if(!EngineProductionSrContractOracle.sceneCut(black,white,w,h)||EngineProductionSrContractOracle.sceneCut(low,low,w,h))throw new AssertionError("scene cut");
  System.out.println("PASS: translation 108 RGB changes; exact border; 2 rejected corruptions; 3 exact fallback modes; 2 scene cases");
 }
 static void expectFailure(Runnable r){try{r.run();}catch(AssertionError expected){return;}throw new AssertionError("corruption accepted");}
}
