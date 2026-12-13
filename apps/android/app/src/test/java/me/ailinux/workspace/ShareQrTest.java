package me.ailinux.workspace;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import org.junit.Test;
import static org.junit.Assert.*;

public class ShareQrTest {
    @Test public void localQrRoundTripUsesExactText()throws Exception{
        String fixture="TEST-ONLY-NOT-A-PAIR-ID";
        BitMatrix matrix=ShareQr.encode(fixture,320);
        assertEquals(320,matrix.getWidth());
        assertEquals(320,matrix.getHeight());
        BinaryBitmap image=new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(
                matrix.getWidth(),matrix.getHeight(),ShareQr.pixels(matrix))));
        assertEquals(fixture,new QRCodeReader().decode(image).getText());
    }
    @Test(expected=IllegalArgumentException.class)
    public void noQrForUnavailableId()throws Exception{ShareQr.encode("",320);}
    @Test(expected=IllegalArgumentException.class)
    public void rejectsOversizeRendering()throws Exception{ShareQr.encode("fixture",4096);}
}
