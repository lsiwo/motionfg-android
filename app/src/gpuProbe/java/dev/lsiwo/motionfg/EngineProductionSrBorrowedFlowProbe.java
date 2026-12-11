package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;
import android.content.res.AssetManager;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Test-only production SR consumer of actual same-context flow/mask textures.
 * Run outside all timed passes; this owns only its diagnostic scratch and programs.
 */
final class EngineProductionSrBorrowedFlowProbe {
    private EngineProductionSrBorrowedFlowProbe() {}
    private static void require(boolean value,String label){if(!value)throw new AssertionError(label);}
    private static void check(String label){GlContext.checkGlError(glGetError(),label);}
    private static void bind(int unit,int texture){glActiveTexture(GL_TEXTURE0+unit);glBindTexture(GL_TEXTURE_2D,texture);}
    private static int link(AssetManager assets,int vertex,String color,String name) throws Exception {
        String source=GlProgram.load(assets,name);
        require(source.contains("/* COLOR_FUNCTIONS */"),"Missing SR color slot");
        int fragment=GlProgram.compile(GL_FRAGMENT_SHADER,source.replace("/* COLOR_FUNCTIONS */",color),name);
        int program=glCreateProgram();glAttachShader(program,vertex);glAttachShader(program,fragment);glLinkProgram(program);
        glDetachShader(program,fragment);glDeleteShader(fragment);
        int[] status=new int[1];glGetProgramiv(program,GL_LINK_STATUS,status,0);
        if(status[0]==0){String log=glGetProgramInfoLog(program);glDeleteProgram(program);throw new AssertionError(name+": "+log);}
        return program;
    }
    private static void allocate(int id,int format,int w,int h){
        require(id!=0,"Production SR allocation");bind(0,id);glTexStorage2D(GL_TEXTURE_2D,1,format,w,h);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        check("Production SR allocation");
    }
    private static void target(int fbo,int tex,int w,int h){
        glBindFramebuffer(GL_FRAMEBUFFER,fbo);glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex,0);
        require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"Production SR framebuffer");glViewport(0,0,w,h);
    }
    private static void uniform(int p,String name,int value){glUniform1i(glGetUniformLocation(p,name),value);}
    private static void sampler(int p,String name,int unit,int tex){uniform(p,name,unit);bind(unit,tex);}
    private static void spatial(int fbo,int block,int resolve,int source,int shift,int output,int w,int h){
        target(fbo,shift,w,h);glUseProgram(block);sampler(block,"image",0,source);uniform(block,"scale",2);glDrawArrays(GL_TRIANGLES,0,3);
        target(fbo,output,w*2,h*2);glUseProgram(resolve);sampler(resolve,"image",0,source);sampler(resolve,"blockShift",1,shift);
        uniform(resolve,"scale",2);glDrawArrays(GL_TRIANGLES,0,3);check("Borrowed flow production spatial");
    }
    private static byte[] read(int fbo,int tex,int w,int h){
        target(fbo,tex,w,h);ByteBuffer b=ByteBuffer.allocateDirect(w*h*4);
        glBindBuffer(GL_PIXEL_PACK_BUFFER,0);glPixelStorei(GL_PACK_ALIGNMENT,1);
        glPixelStorei(GL_PACK_ROW_LENGTH,0);glPixelStorei(GL_PACK_SKIP_ROWS,0);glPixelStorei(GL_PACK_SKIP_PIXELS,0);
        glReadPixels(0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,b);check("Borrowed flow readback");
        byte[] result=new byte[b.capacity()];b.position(0);b.get(result);return result;
    }
    static String run(AssetManager assets,int vertex,String color,int w,int h,int oldSource,int source,
            int reverse,int mask,int encoding,int tile,int range,float[] dx,float[] dy,float[] confidence,int mode,int movingTrusted) throws Exception {
        // Bounded only to the 32x24 diagnostic. No production allocation changes.
        require(w==32&&h==24&&mode>=0&&mode<=3,"Borrowed flow fixture geometry");
        require(reverse!=mask&&glIsTexture(reverse)&&glIsTexture(mask),"Borrowed SR textures");
        int ow=w*2,oh=h*2;int[] p=new int[4],t=new int[5],fbo=new int[1];
        try {
            p[0]=link(assets,vertex,color,"engine_sr_block.frag");p[1]=link(assets,vertex,color,"engine_sr_resolve.frag");
            p[2]=link(assets,vertex,color,"engine_sr_scene.frag");p[3]=link(assets,vertex,color,"engine_sr_temporal.frag");
            glGenTextures(t.length,t,0);allocate(t[0],GL_RGBA32UI,w,h);
            for(int i=1;i<=3;i++)allocate(t[i],GL_RGBA8,ow,oh);
            // RGBA8 scene readback for portable diagnostics; runtime uses R8 red channel.
            allocate(t[4],GL_RGBA8,1,1);glGenFramebuffers(1,fbo,0);require(fbo[0]!=0,"Borrowed flow FBO");
            spatial(fbo[0],p[0],p[1],oldSource,t[0],t[1],w,h);
            spatial(fbo[0],p[0],p[1],source,t[0],t[2],w,h);
            target(fbo[0],t[4],1,1);glUseProgram(p[2]);sampler(p[2],"previousImage",0,oldSource);
            sampler(p[2],"currentImage",1,source);glDrawArrays(GL_TRIANGLES,0,3);check("Borrowed flow scene");
            target(fbo[0],t[3],ow,oh);glUseProgram(p[3]);sampler(p[3],"lowImage",0,source);
            sampler(p[3],"currentImage",1,t[2]);sampler(p[3],"historyImage",2,t[1]);
            sampler(p[3],"reverseFlow",3,reverse);sampler(p[3],"reverseMask",4,mask);sampler(p[3],"sceneGate",5,t[4]);
            uniform(p[3],"scale",2);uniform(p[3],"tileSize",tile);uniform(p[3],"encoding",encoding);
            glUniform1f(glGetUniformLocation(p[3],"flowRange"),range);glUniform1f(glGetUniformLocation(p[3],"weight"),.08f);
            glDrawArrays(GL_TRIANGLES,0,3);check("Borrowed flow production temporal");
            byte[] actual=read(fbo[0],t[3],ow,oh),current=read(fbo[0],t[2],ow,oh),history=read(fbo[0],t[1],ow,oh);
            byte[] low=read(fbo[0],source,w,h),oldLow=read(fbo[0],oldSource,w,h);
            boolean cut=(read(fbo[0],t[4],1,1)[0]&255)>127;
            require(cut==EngineProductionSrContractOracle.sceneCut(oldLow,low,w,h),"Borrowed flow scene parity");
            EngineProductionSrContractOracle.Result expected=EngineProductionSrContractOracle.evaluate(w,h,low,current,history,dx,dy,confidence,cut,.08);
            int max=EngineProductionSrContractOracle.verify(expected,current,actual,w,h),actualChanged=0;
            for(int i=0;i<ow*oh;i++)for(int c=0;c<3;c++)if(actual[4*i+c]!=current[4*i+c])actualChanged++;
            if(mode==2)require(expected.acceptedBlocks==0&&Arrays.equals(actual,current),"Flat production SR must fall back exactly");
            if(mode==3)require(!cut&&movingTrusted>=0&&movingTrusted<=ow*oh,"Moderate translation scene control");
            String localMask=EngineLocalHistoryMaskGpuProbe.run(vertex,color,w,h,2,encoding,tile,range,
                    t[2],t[1],reverse,mask,dx,dy,confidence,current,history,mode);
            return "MOTIONFG_PRODUCTION_FLOW_SR: mode="+mode+" rgb_channels="+(ow*oh*3)
                    +" accepted_blocks="+expected.acceptedBlocks+" expected_changed="+expected.changedChannels
                    +" actual_changed="+actualChanged+" scene_cut="+cut+" max_code_error="+max+(mode==3?" trusted_moving="+movingTrusted:"")+" scope=offscreen-only\n"+localMask;
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER,0);
            for(int i=0;i<6;i++)bind(i,0);
            if(fbo[0]!=0)glDeleteFramebuffers(1,fbo,0);glDeleteTextures(t.length,t,0);
            for(int program:p)if(program!=0)glDeleteProgram(program);
        }
    }
}
