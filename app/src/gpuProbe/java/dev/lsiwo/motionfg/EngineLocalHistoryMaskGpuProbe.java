package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;

import java.nio.ByteBuffer;
import java.util.Locale;

/** Research-only GLES tile mask using the live reverse-flow and consistency textures. */
final class EngineLocalHistoryMaskGpuProbe {
    private static final double MAX_LINEAR_SRGB_DELTA = 0.02;
    private static final int SCALE = 2;
    private static final int FLOW_TILE = 8;
    private static final int SUB_TILE = FLOW_TILE / 2;
    private static final String FRAGMENT =
            "#version 300 es\n"
            + "precision highp float;\nprecision highp int;\n"
            + "uniform int scale;\n"
            + "uniform highp sampler2D currentImage,historyImage;\n"
            + "out vec4 color;\n"
            + "/* COLOR_FUNCTIONS */\n"
            + "vec3 rgb(highp sampler2D image,ivec2 p){return toLinearSrgb(texelFetch(image,p,0).rgb);}\n"
            + "vec3 prior(vec2 p){\n"
            + " ivec2 a=ivec2(floor(p)),b=min(a+1,textureSize(historyImage,0)-1);vec2 f=p-vec2(a);\n"
            + " return mix(mix(rgb(historyImage,a),rgb(historyImage,ivec2(b.x,a.y)),f.x),\n"
            + "             mix(rgb(historyImage,ivec2(a.x,b.y)),rgb(historyImage,b),f.x),f.y);\n"
            + "}\n"
            + "/* MOTION_FIELDS */\n"
            + "void main(){\n"
            + " ivec2 tile=ivec2(gl_FragCoord.xy),outSize=textureSize(currentImage,0);\n"
            + " int subTileSize=tileSize/2;\n"
            + " ivec2 origin=tile*subTileSize*scale;\n"
            + " ivec2 extent=min(ivec2(subTileSize*scale),outSize-origin);\n"
            + " bool flowOk=true,residualOk=true;\n"
            + " for(int y=0;y<8;y++){if(y>=extent.y)break;\n"
            + "  for(int x=0;x<8;x++){if(x>=extent.x)break;\n"
            + "   ivec2 p=origin+ivec2(x,y);vec3 motion=motionAt(p);\n"
            + "   if(motion.z<0.75){flowOk=false;break;}\n"
            + "   vec3 now=rgb(currentImage,p),hist=prior(vec2(p)+motion.xy);\n"
            + "   float residual=max(max(abs(now.r-hist.r),abs(now.g-hist.g)),abs(now.b-hist.b));\n"
            + "   if(!(residual<=0.02)){residualOk=false;break;}\n"
            + "  }\n"
            + "  if(!flowOk||!residualOk)break;\n"
            + " }\n"
            + " color=vec4(flowOk&&residualOk?1.0:0.0,0.0,0.0,1.0);\n"
            + "}\n";

    private EngineLocalHistoryMaskGpuProbe() {}

    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void check(String message){GlContext.checkGlError(glGetError(),message);}
    private static void bind(int unit,int texture){glActiveTexture(GL_TEXTURE0+unit);glBindTexture(GL_TEXTURE_2D,texture);}
    private static int location(int program,String name){
        int value=glGetUniformLocation(program,name);
        require(value>=0,"Missing local history-mask uniform: "+name);
        return value;
    }
    private static int link(int vertex,String color,String label){
        String source=FRAGMENT.replace("/* COLOR_FUNCTIONS */",color)
                .replace("/* MOTION_FIELDS */",EngineTemporalSrGpuFlowProbe.MOTION_FIELDS);
        require(!source.contains("/* "),"Unresolved local history-mask shader slot");
        int fragment=GlProgram.compile(GL_FRAGMENT_SHADER,source,label);
        int program=glCreateProgram();
        glAttachShader(program,vertex);glAttachShader(program,fragment);glLinkProgram(program);
        glDetachShader(program,fragment);glDeleteShader(fragment);
        int[] status=new int[1];glGetProgramiv(program,GL_LINK_STATUS,status,0);
        if(status[0]==0){
            String log=glGetProgramInfoLog(program);glDeleteProgram(program);
            throw new AssertionError(label+": "+log);
        }
        return program;
    }
    private static int texture(int width,int height){
        int[] id=new int[1];glGenTextures(1,id,0);require(id[0]!=0,"Local mask texture allocation");
        bind(0,id[0]);glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,width,height);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        check("Local mask texture allocation");return id[0];
    }
    private static double decode(int code){
        double value=code/255.0;
        return value<=0.04045?value/12.92:Math.pow((value+0.055)/1.055,2.4);
    }
    private static double rgb(byte[] image,int pixel,int channel){return decode(image[4*pixel+channel]&255);}
    private static double sample(byte[] history,int width,int height,double x,double y,int channel){
        int x0=(int)Math.floor(x),y0=(int)Math.floor(y),x1=Math.min(x0+1,width-1),y1=Math.min(y0+1,height-1);
        double fx=x-x0,fy=y-y0;
        double top=rgb(history,y0*width+x0,channel)*(1-fx)+rgb(history,y0*width+x1,channel)*fx;
        double bottom=rgb(history,y1*width+x0,channel)*(1-fx)+rgb(history,y1*width+x1,channel)*fx;
        return top*(1-fy)+bottom*fy;
    }
    private static boolean validMotion(int i,int width,int height,float[] dx,float[] dy,float[] confidence){
        double x=dx[i],y=dy[i],c=confidence[i];
        return Double.isFinite(x)&&Double.isFinite(y)&&Double.isFinite(c)
                &&c>=0.75&&c<=1.0&&Math.hypot(x,y)<=32.0
                &&i%width+x>=0.0&&i%width+x<=width-1
                &&i/width+y>=0.0&&i/width+y<=height-1;
    }
    private static double residual(byte[] current,byte[] history,int width,int height,int i,double x,double y){
        double result=0.0;
        for(int c=0;c<3;c++)result=Math.max(result,Math.abs(rgb(current,i,c)-sample(history,width,height,x,y,c)));
        return result;
    }

    static String run(int vertex,String color,int width,int height,int scale,int encoding,int tileSize,int flowRange,
            int currentTexture,int historyTexture,int reverseFlow,int reverseMask,
            float[] dx,float[] dy,float[] confidence,byte[] current,byte[] history,int mode){
        require(width==32&&height==24&&scale==SCALE&&tileSize==FLOW_TILE,
                "Local mask fixture expects 32x24, scale 2 and flow tile 8");
        require(mode>=0&&mode<=3&&encoding>=0&&encoding<=1&&flowRange>=1,
                "Local mask fixture metadata");
        require(reverseFlow!=reverseMask&&glIsTexture(reverseFlow)&&glIsTexture(reverseMask),
                "Local mask requires borrowed live flow and consistency textures");
        int outWidth=width*scale,outHeight=height*scale,pixels=outWidth*outHeight;
        require(dx.length==pixels&&dy.length==pixels&&confidence.length==pixels
                &&current.length==pixels*4&&history.length==pixels*4,"Local mask CPU/GPU input lengths");
        int maskWidth=(width+SUB_TILE-1)/SUB_TILE,maskHeight=(height+SUB_TILE-1)/SUB_TILE;
        int program=0,output=0,framebuffer=0;
        try{
            program=link(vertex,color,"Local temporal history mask");
            output=texture(maskWidth,maskHeight);
            int[] fbo=new int[1];glGenFramebuffers(1,fbo,0);framebuffer=fbo[0];
            require(framebuffer!=0,"Local mask framebuffer allocation");
            glBindFramebuffer(GL_FRAMEBUFFER,framebuffer);
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,output,0);
            require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"Local mask framebuffer incomplete");
            glViewport(0,0,maskWidth,maskHeight);
            glUseProgram(program);
            glUniform1i(location(program,"scale"),scale);
            glUniform1i(location(program,"currentImage"),0);
            glUniform1i(location(program,"historyImage"),1);
            glUniform1i(location(program,"reverseFlow"),2);
            glUniform1i(location(program,"reverseMask"),3);
            glUniform1i(location(program,"tileSize"),tileSize);
            glUniform1i(location(program,"encoding"),encoding);
            glUniform1f(location(program,"flowRange"),flowRange);
            glUniform2i(location(program,"sourceSize"),width,height);
            bind(0,currentTexture);bind(1,historyTexture);bind(2,reverseFlow);bind(3,reverseMask);
            glDrawArrays(GL_TRIANGLES,0,3);check("Local temporal history-mask GLES dispatch");
            ByteBuffer readback=ByteBuffer.allocateDirect(maskWidth*maskHeight*4);
            glBindBuffer(GL_PIXEL_PACK_BUFFER,0);glPixelStorei(GL_PACK_ALIGNMENT,1);
            glPixelStorei(GL_PACK_ROW_LENGTH,0);glPixelStorei(GL_PACK_SKIP_ROWS,0);glPixelStorei(GL_PACK_SKIP_PIXELS,0);
            glReadPixels(0,0,maskWidth,maskHeight,GL_RGBA,GL_UNSIGNED_BYTE,readback);
            check("Local temporal history-mask readback");

            int trustedPixels=0,acceptedTiles=0,acceptedPixels=0,flowRejectedTiles=0,residualRejectedTiles=0,mismatches=0;
            double maxAcceptedResidual=0.0;
            for(int i=0;i<pixels;i++)if(validMotion(i,outWidth,outHeight,dx,dy,confidence))trustedPixels++;
            for(int ty=0;ty<maskHeight;ty++)for(int tx=0;tx<maskWidth;tx++){
                int x0=tx*SUB_TILE*scale,y0=ty*SUB_TILE*scale;
                int x1=Math.min(outWidth,x0+SUB_TILE*scale),y1=Math.min(outHeight,y0+SUB_TILE*scale);
                boolean flowOk=true,residualOk=true;double tileMax=0.0;
                for(int y=y0;y<y1&&flowOk&&residualOk;y++)for(int x=x0;x<x1;x++){
                    int i=y*outWidth+x;
                    if(!validMotion(i,outWidth,outHeight,dx,dy,confidence)){flowOk=false;break;}
                    double d=residual(current,history,outWidth,outHeight,i,x+dx[i],y+dy[i]);
                    tileMax=Math.max(tileMax,d);
                    if(d>MAX_LINEAR_SRGB_DELTA){residualOk=false;break;}
                }
                boolean accepted=flowOk&&residualOk;
                int tileIndex=ty*maskWidth+tx,red=readback.get(4*tileIndex)&255;
                int green=readback.get(4*tileIndex+1)&255,blue=readback.get(4*tileIndex+2)&255,alpha=readback.get(4*tileIndex+3)&255;
                int wanted=accepted?255:0;
                if(red!=wanted||green!=0||blue!=0||alpha!=255)mismatches++;
                require(red==0||red==255,"Local mask output is not binary");
                if(accepted){
                    acceptedTiles++;acceptedPixels+=(x1-x0)*(y1-y0);
                    maxAcceptedResidual=Math.max(maxAcceptedResidual,tileMax);
                }else if(!flowOk)flowRejectedTiles++;else residualRejectedTiles++;
            }
            require(mismatches==0,"Local mask GLES/CPU oracle mismatch: "+mismatches);
            require(flowRejectedTiles+residualRejectedTiles+acceptedTiles==maskWidth*maskHeight,
                    "Local mask tile accounting");
            require(maxAcceptedResidual<=MAX_LINEAR_SRGB_DELTA+1.0e-7,"Accepted local tile exceeds residual gate");
            if(mode==0)require(trustedPixels>0&&acceptedTiles>0,"Static positive-control mask is vacuous");
            if(mode==2)require(trustedPixels==0&&acceptedTiles==0,"Flat flow must reject all local history tiles");
            return String.format(Locale.US,
                    "MOTIONFG_LOCAL_HISTORY_MASK_GPU: mode=%d tiles=%d accepted_tiles=%d accepted_pixels=%d flow_rejected_tiles=%d residual_rejected_tiles=%d trusted_pixels=%d max_accepted_residual=%.6f mismatches=%d scope=offscreen-only",
                    mode,maskWidth*maskHeight,acceptedTiles,acceptedPixels,flowRejectedTiles,residualRejectedTiles,
                    trustedPixels,maxAcceptedResidual,mismatches);
        }finally{
            glBindFramebuffer(GL_FRAMEBUFFER,0);
            for(int unit=0;unit<4;unit++)bind(unit,0);
            if(framebuffer!=0)glDeleteFramebuffers(1,new int[]{framebuffer},0);
            if(output!=0)glDeleteTextures(1,new int[]{output},0);
            if(program!=0)glDeleteProgram(program);
        }
    }
}
