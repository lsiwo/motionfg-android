package dev.lsiwo.motionfg;

import java.util.function.BooleanSupplier;

/** Research-only owner for the dedicated Android GLES transport.
 * Construct, execute and close on the same external worker thread.
 * Never retry a failed or cancelled batch. Only a later admitted request
 * can recreate an unshared context, under an explicit session attempt cap.
 * No CPU substitution, no renderer calls and no production admission. */
final class Mfg1AndroidGlesOwner implements Mfg1GlesBatchBridge.Transport, AutoCloseable {
    private final Thread owner=Thread.currentThread();
    private final int maxRows,maxContexts;
    private final long timeoutNs,recoveryDelayNs;
    private Mfg1AndroidGlesTransport transport;
    private int attempts;
    private boolean closed,disabled,busy,retired;
    private long retiredAt;

    Mfg1AndroidGlesOwner(int maxRows,long timeoutNs,int maxContexts,long recoveryDelayNs){
        if(maxRows<1||maxRows>EngineInferenceWorker.MAX_ROWS||
                timeoutNs<1||timeoutNs>2_000_000_000L||
                maxContexts<1||maxContexts>8||
                recoveryDelayNs<0||recoveryDelayNs>2_000_000_000L)
            throw new IllegalArgumentException("Invalid MFG1 owner limits");
        this.maxRows=maxRows;this.timeoutNs=timeoutNs;
        this.maxContexts=maxContexts;this.recoveryDelayNs=recoveryDelayNs;
    }
    private void requireOwner(){
        if(Thread.currentThread()!=owner)throw new IllegalStateException("Wrong MFG1 owner thread");
    }
    int contextAttempts(){requireOwner();return attempts;}
    boolean unavailable(){requireOwner();return closed||disabled;}
    private void retire(){
        Mfg1AndroidGlesTransport old=transport;
        transport=null;
        retired=true;retiredAt=System.nanoTime();
        if(attempts>=maxContexts)disabled=true;
        if(old!=null){
            try{old.close();}
            catch(RuntimeException|Error failure){
                // If destruction cannot be confirmed, never recreate in this owner.
                disabled=true;throw failure;
            }
        }
    }
    @Override public float[] execute(int rows,float[] features,float[] coefficients,BooleanSupplier current){
        requireOwner();
        if(closed||disabled||busy)throw new IllegalStateException("MFG1 owner unavailable");
        if(current==null||rows<1||rows>maxRows||features==null||features.length!=rows*12||
                coefficients==null||coefficients.length!=228)
            throw new IllegalArgumentException("Invalid MFG1 owner request");
        if(!current.getAsBoolean()||Thread.currentThread().isInterrupted())return null;
        busy=true;
        try{
            if(transport==null){
                if(attempts>=maxContexts){disabled=true;throw new IllegalStateException("MFG1 context limit");}
                if(retired&&System.nanoTime()-retiredAt<recoveryDelayNs)
                    throw new IllegalStateException("MFG1 recovery cooldown");
                attempts++;
                try{transport=new Mfg1AndroidGlesTransport(maxRows,timeoutNs);}
                catch(Mfg1AndroidGlesTransport.Unsupported failure){
                    disabled=true;throw failure;
                }catch(RuntimeException|Error failure){
                    // Initialization failure may involve uncertain EGL teardown.
                    disabled=true;throw failure;
                }
            }
            if(!current.getAsBoolean()||Thread.currentThread().isInterrupted())return null;
            final float[] result;
            try{
                result=transport.execute(rows,features,coefficients,current);
            }catch(RuntimeException|Error failure){
                try{retire();}catch(RuntimeException|Error cleanup){failure.addSuppressed(cleanup);}
                throw failure;
            }
            if(transport.isRetired())retire();
            return current.getAsBoolean()?result:null;
        }finally{busy=false;}
    }
    @Override public void close(){
        requireOwner();
        if(closed)return;
        if(busy)throw new IllegalStateException("Cannot close active MFG1 owner");
        closed=true;retire();
    }
}
