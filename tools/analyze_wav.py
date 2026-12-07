# -*- coding: utf-8 -*-
import wave, struct, math, sys

def analyze(path, label):
    w = wave.open(path, 'rb')
    n = w.getnframes()
    sr = w.getframerate()
    ch = w.getnchannels()
    sw = w.getsampwidth()
    raw = w.readframes(n)
    w.close()
    # 转 16bit 单声道（左声道）
    if sw == 2:
        fmt = '<%dh' % (len(raw) // 2)
        alls = struct.unpack(fmt, raw)
    elif sw == 3:
        # 24bit
        alls = []
        for i in range(0, len(raw), 3):
            b = raw[i:i+3]
            v = b[0] | (b[1] << 8) | (b[2] << 16)
            if v & 0x800000: v -= 0x1000000
            alls.append(v >> 8)
    else:
        alls = []
    # 取左声道
    samples = alls[0::ch]
    N = len(samples)
    mx = max(abs(s) for s in samples)
    print('\n' + '='*60)
    print('FILE: %s (%s)' % (path, label))
    print('ch=%d sr=%d sw=%d dur=%.2fs peak=%d (%.2f)' % (ch, sr, sw, n/float(sr), mx, mx/32767.0))

    # 分段能量
    seg = N // 20
    print('--- ENERGY (20 segs) ---')
    for i in range(20):
        a, b = i*seg, min((i+1)*seg, N)
        cc = samples[a:b]
        rms = math.sqrt(sum(float(x)*x for x in cc)/max(1,len(cc)))
        if i % 5 == 0 or i < 3:
            print('  t=%5.2fs rms=%7.1f %s' % (a/float(sr), rms, '#'*int(rms/150)))

    # 找最响段做FFT
    def fft(chunk):
        N2=1
        while N2*2 <= len(chunk): N2*=2
        xs=chunk[:N2]
        win=[0.5*(1-math.cos(2*math.pi*i/(N2-1))) for i in range(N2)]
        re=[xs[i]*win[i] for i in range(N2)]
        im=[0.0]*N2
        j=0
        for i in range(1,N2):
            bit=N2>>1
            while j & bit:
                j^=bit; bit>>=1
            j|=bit
            if i<j:
                re[i],re[j]=re[j],re[i]; im[i],im[j]=im[j],im[i]
        length=2
        while length<=N2:
            ang=-2*math.pi/length; wr=math.cos(ang); wi=math.sin(ang)
            half=length>>1
            for i in range(0,N2,length):
                cr,ci=1.0,0.0
                for k in range(half):
                    ur,ui=re[i+k],im[i+k]
                    vr=re[i+k+half]*cr-im[i+k+half]*ci
                    vi=re[i+k+half]*ci+im[i+k+half]*cr
                    re[i+k]=ur+vr; im[i+k]=ui+vi
                    re[i+k+half]=ur-vr; im[i+k+half]=ui-vi
                    cr,ci=cr*wr-ci*wi,cr*wi+ci*wr
            length<<=1
        return [math.sqrt(re[i]*re[i]+im[i]*im[i]) for i in range(N2//2)], N2

    win_len=8192
    best_start,best_rms=0,0
    for st in range(0, N-win_len, win_len//2):
        c=samples[st:st+win_len]
        r=math.sqrt(sum(float(x)*x for x in c)/win_len)
        if r>best_rms:
            best_rms,best_start=r,st
    mag,N2=fft(samples[best_start:best_start+win_len])
    total=sum(mag) or 1
    bands=[(0,80),(80,160),(160,300),(300,500),(500,800),(800,1200),(1200,2000),(2000,3000),(3000,5000),(5000,8000),(8000,12000),(12000,16000),(16000,22050)]
    print('--- BAND ENERGY (loudest window t=%.2fs) ---' % (best_start/float(sr)))
    for lo,hi in bands:
        s=0.0
        for k in range(N2//2):
            f=k*sr/float(N2)
            if lo<=f<hi: s+=mag[k]*mag[k]
        pct=100.0*s/(total*total) if total else 0
        print('  %5d-%5dHz %6.2f%% %s' % (lo,hi,pct,'#'*int(pct*2)))
    num=den=0.0
    for k in range(N2//2):
        f=k*sr/float(N2); num+=f*mag[k]*mag[k]; den+=mag[k]*mag[k]
    print('  SPECTRAL_CENTROID=%.1f Hz' % (num/den if den else 0))
    # 低频峰值
    pl=[]
    for k in range(1,N2//2-1):
        f=k*sr/float(N2)
        if 20<=f<=400 and mag[k]>mag[k-1] and mag[k]>mag[k+1]: pl.append((mag[k],f))
    pl.sort(reverse=True)
    print('--- LOW FREQ PEAKS (20-400) ---')
    for m,f in pl[:8]: print('  %.1f Hz mag=%.0f' % (f,m))
    # 总体峰值
    ap=[]
    for k in range(1,N2//2-1):
        if mag[k]>mag[k-1] and mag[k]>mag[k+1]: ap.append((mag[k],k*sr/float(N2)))
    ap.sort(reverse=True)
    print('--- TOP 12 PEAKS ---')
    for m,f in ap[:12]: print('  %.1f Hz mag=%.0f' % (f,m))

if __name__ == '__main__':
    import argparse
    ap = argparse.ArgumentParser(description='Guitar tone spectral analysis (pure stdlib)')
    ap.add_argument('wav', nargs='?', default='samples/guitar_ref.wav')
    ap.add_argument('--label', default=None)
    a = ap.parse_args()
    analyze(a.wav, a.label or a.wav.split('/')[-1])
