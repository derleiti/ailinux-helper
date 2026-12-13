package me.ailinux.workspace;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

/** In-memory QR rendering only. No Android context, storage or network client. */
final class ShareQr {
    private ShareQr() {}
    static BitMatrix encode(String value,int size)throws WriterException{
        if(value==null||value.isEmpty()||value.length()>128||size<128||size>1024)
            throw new IllegalArgumentException("Invalid QR input");
        return new QRCodeWriter().encode(value,BarcodeFormat.QR_CODE,size,size);
    }
    static int[] pixels(BitMatrix matrix){
        int width=matrix.getWidth(),height=matrix.getHeight();
        int[] pixels=new int[width*height];
        for(int y=0;y<height;y++)for(int x=0;x<width;x++)
            pixels[y*width+x]=matrix.get(x,y)?0xff000000:0xffffffff;
        return pixels;
    }
}
