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
        System.out.println("SR_INPUT_CONTINUITY: "+checks+" checks passed");
    }
}
