package dev.lsiwo.motionfg;

final class EngineSrInputContinuityTest {
    private static int checks;
    private static void expect(boolean actual,boolean expected,String label) {
        if(actual!=expected)throw new AssertionError(label);
        checks++;
    }
    public static void main(String[] args) {
        EngineSrInputContinuity c=new EngineSrInputContinuity();
        expect(c.observeCapture(false,false,0,0,false),true,"first screen");
        expect(c.observeCapture(false,false,0,0,false),false,"equal screen values");
        expect(c.observeCapture(false,false,4,0,false),true,"transfer only");
        expect(c.observeCapture(false,false,4,1,false),true,"gamut only");
        expect(c.observeCapture(false,false,4,1,true),true,"range only");
        expect(c.observeCapture(false,false,4,1,true),false,"same signal");
        expect(c.observeCapture(true,false,4,1,true),true,"screen to decoder");
        expect(c.observeCapture(true,false,4,1,true),false,"same decoder");
        expect(c.observeCapture(true,true,4,1,true),true,"YUV path change");
        expect(c.observeCapture(true,true,4,1,true),false,"same YUV");
        expect(c.observeCapture(true,false,4,1,true),true,"YUV to RGB");
        expect(c.observeDemo(),true,"decoder to demo");
        expect(c.observeDemo(),false,"same demo");
        expect(c.observeCapture(false,false,0,0,false),true,"demo to screen");
        expect(c.observeCapture(false,false,0,0,false),false,"screen stable");
        c.reset();
        expect(c.observeCapture(false,false,0,0,false),true,"resource reset same signal");
        expect(c.observeCapture(false,false,0,0,false),false,"stable after reset");
        try { c.observeCapture(false,true,0,0,false); throw new AssertionError("invalid YUV accepted"); }
        catch(IllegalArgumentException expected){checks++;}
        expect(c.observeCapture(false,false,0,0,false),false,"invalid observation cannot mutate state");
        final long gap=120_000_000L;
        expect(c.observeSourceTimestamp(1,gap),true,"first raw source sample");
        expect(c.observeSourceTimestamp(1+gap,gap),false,"exact gap limit");
        expect(c.observeSourceTimestamp(2+2*gap,gap),true,"gap above limit");
        expect(c.observeSourceTimestamp(3+2*gap,gap),false,"new anchor after gap");
        expect(c.observeSourceTimestamp(3+2*gap,gap),true,"duplicate raw timestamp");
        expect(c.observeSourceTimestamp(4+2*gap,gap),true,"duplicate must not seed next pair");
        expect(c.observeSourceTimestamp(5+2*gap,gap),false,"recovered cadence");
        expect(c.observeSourceTimestamp(4+2*gap,gap),true,"backward raw timestamp");
        expect(c.observeSourceTimestamp(6+2*gap,gap),true,"rollback must not seed next pair");
        expect(c.observeSourceTimestamp(0,gap),true,"unknown raw timestamp");
        expect(c.observeSourceTimestamp(-1,gap),true,"negative raw timestamp");
        expect(c.observeSourceTimestamp(7+2*gap,gap),true,"first valid after unknown");
        expect(c.observeSourceTimestamp(Long.MAX_VALUE,gap),true,"large positive gap without overflow");
        expect(c.observeSourceTimestamp(Long.MIN_VALUE,gap),true,"negative extreme without overflow");
        expect(c.observeSourceTimestamp(100,gap),true,"new raw anchor");
        expect(c.observeCapture(false,false,4,0,false),true,"signal switch resets clock");
        expect(c.observeSourceTimestamp(101,gap),true,"no reuse across color switch");
        expect(c.observeSourceTimestamp(102,gap),false,"stable after color switch");
        try { c.observeSourceTimestamp(103,0); throw new AssertionError("invalid gap accepted"); }
        catch(IllegalArgumentException expected){checks++;}
        expect(c.observeSourceTimestamp(103,gap),false,"invalid gap does not mutate clock");
        c.reset();
        expect(c.observeSourceTimestamp(104,gap),true,"resource reset clears clock");
        System.out.println("SR_INPUT_CONTINUITY: "+checks+" checks passed");
    }
}
