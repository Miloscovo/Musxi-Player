#define MUSXI_COMPOSITION_TEST
#include "../src/cef/composition_surface.hpp"
#include <stdexcept>

static void check(bool value) {
    if(!value)throw std::runtime_error("Window composition regression");
}

// Read back a real D3D texture with independent source stride, target offset and mapped pitch.
static void checkRegionUpload() {
    using Microsoft::WRL::ComPtr;
    ComPtr<ID3D11Device> device;
    ComPtr<ID3D11DeviceContext> context;
    check(SUCCEEDED(D3D11CreateDevice(nullptr,D3D_DRIVER_TYPE_WARP,nullptr,D3D11_CREATE_DEVICE_BGRA_SUPPORT,
        nullptr,0,D3D11_SDK_VERSION,&device,nullptr,&context)));
    D3D11_TEXTURE2D_DESC desc{};
    desc.Width=13;desc.Height=9;desc.MipLevels=desc.ArraySize=desc.SampleDesc.Count=1;
    desc.Format=DXGI_FORMAT_B8G8R8A8_UNORM;
    std::uint32_t background[9][13]{},source[7][11]{};
    for(int y=0;y<7;++y)for(int x=0;x<11;++x)source[y][x]=0x80100000u+(y<<8)+x;
    const D3D11_SUBRESOURCE_DATA initial{background,sizeof(background[0]),0};
    ComPtr<ID3D11Texture2D> target,readback;
    check(SUCCEEDED(device->CreateTexture2D(&desc,&initial,&target)));
    desc.Usage=D3D11_USAGE_STAGING;desc.CPUAccessFlags=D3D11_CPU_ACCESS_READ;
    check(SUCCEEDED(device->CreateTexture2D(&desc,nullptr,&readback)));
    uploadCompositionPixels(context.Get(),target.Get(),reinterpret_cast<const std::uint8_t*>(source),
        11,{2,1,8,5},{5,3});
    context->CopyResource(readback.Get(),target.Get());
    D3D11_MAPPED_SUBRESOURCE mapped{};
    check(SUCCEEDED(context->Map(readback.Get(),0,D3D11_MAP_READ,0,&mapped)));
    for(int y=0;y<9;++y) {
        const auto row=static_cast<const std::uint8_t*>(mapped.pData)+y*mapped.RowPitch;
        for(int x=0;x<13;++x) {
            const auto expected=x>=5 && x<11 && y>=3 && y<7?source[y-2][x-3]:0u;
            check(reinterpret_cast<const std::uint32_t*>(row)[x]==expected);
        }
    }
    context->Unmap(readback.Get(),0);
}

// Replace the backing surface only in this test. The next valid view rectangle
// lies outside it, forcing a real BeginDraw failure without resetting the GPU.
struct CompositionFault {
    static void replaceBitmap(CompositionSurface& surface) {
        surface.bitmap_.Reset();
        check(SUCCEEDED(surface.composition_->CreateSurface(1,1,DXGI_FORMAT_B8G8R8A8_UNORM,
            DXGI_ALPHA_MODE_PREMULTIPLIED,&surface.bitmap_)));
    }
};

// Exercise physical buffers for several DIP scales without changing desktop settings.
static void checkScaledFrames(HWND window) {
    CompositionSurface surface;
    for(int dpi:{96,120,144,192,144,120,96}) {
        const int width=MulDiv(401,dpi,96),height=MulDiv(273,dpi,96);
        check(SetWindowPos(window,nullptr,0,0,width,height,SWP_NOMOVE|SWP_NOZORDER|SWP_NOACTIVATE)!=FALSE);
        surface.invalidateRegion();
        std::vector<std::uint32_t> pixels(width*height,0x80402010u);
        const size_t full=pixels.size()*sizeof(pixels[0]);
        for(int i=0;i<128;++i) {
            // Replace the device while the view size is unchanged.
            if(i==64)surface.clear();
            const int x=(i*31)%(width-12),y=(i*19)%(height-8);
            const RECT area{x,y,x+13,y+9};
            const unsigned alpha=(i*255u)/127u;
            for(int row=y;row<area.bottom;++row)
                std::fill_n(pixels.data()+row*width+x,13,(alpha<<24)|(alpha<<8));
            PaintSample sample;
            check(surface.paint(window,false,pixels.data(),width,height,&sample,&area));
            const auto expected=i%64==0?full:13u*9*4;
            check(sample.copied==expected && sample.uploaded==expected && !sample.outside);
            check(surface.matchesView(pixels.data(),full) && !surface.regionFailed());
            check(surface.alphaAt(x+12,y+8)==static_cast<int>(alpha));
        }
    }
}

static void checkAcceleratedPaint(HWND window) {
    if(!CompositionSurface::supportsHardwareSharedTexture())return;
    using Microsoft::WRL::ComPtr;
    ComPtr<ID3D11Device> device;
    ComPtr<ID3D11DeviceContext> context;
    check(SUCCEEDED(D3D11CreateDevice(nullptr,D3D_DRIVER_TYPE_HARDWARE,nullptr,D3D11_CREATE_DEVICE_BGRA_SUPPORT,
        nullptr,0,D3D11_SDK_VERSION,&device,nullptr,&context)));
    constexpr int w=640,h=480;
    check(SetWindowPos(window,nullptr,0,0,w,h,SWP_NOMOVE|SWP_NOZORDER|SWP_NOACTIVATE)!=FALSE);
    D3D11_TEXTURE2D_DESC desc{};
    desc.Width=w;desc.Height=h;desc.MipLevels=desc.ArraySize=desc.SampleDesc.Count=1;
    desc.Format=DXGI_FORMAT_B8G8R8A8_UNORM;desc.Usage=D3D11_USAGE_DEFAULT;
    desc.BindFlags=D3D11_BIND_SHADER_RESOURCE|D3D11_BIND_RENDER_TARGET;
    desc.MiscFlags=D3D11_RESOURCE_MISC_SHARED_NTHANDLE|D3D11_RESOURCE_MISC_SHARED;
    std::vector<std::uint32_t> pixels(w*h,0x80204060u);
    D3D11_SUBRESOURCE_DATA init{pixels.data(),static_cast<UINT>(w*4),0};
    ComPtr<ID3D11Texture2D> sharedTex;
    check(SUCCEEDED(device->CreateTexture2D(&desc,&init,&sharedTex)));
    ComPtr<IDXGIResource1> res1;
    check(SUCCEEDED(sharedTex.As(&res1)));
    HANDLE handle=nullptr;
    check(SUCCEEDED(res1->CreateSharedHandle(nullptr,DXGI_SHARED_RESOURCE_READ,nullptr,&handle)) && handle);
    context->Flush();
    CompositionSurface surface;
    int outW=0,outH=0;
    check(surface.paintAccelerated(window,false,handle,nullptr,true,&outW,&outH));
    check(surface.acceleratedActive() && outW==w && outH==h);
    check(surface.alphaAt(100,100)==0x80);
    // Partial dirty update through shared texture
    const RECT dirty{40,50,120,90};
    std::vector<std::uint32_t> patch(80*40,0xc0306090u);
    const D3D11_BOX patchBox{40,50,0,120,90,1};
    context->UpdateSubresource(sharedTex.Get(),0,&patchBox,patch.data(),80*4,0);
    context->Flush();
    check(surface.paintAccelerated(window,false,handle,&dirty,true));
    check(surface.alphaAt(60,60)==0xc0 && surface.alphaAt(10,10)==0x80);
    // Ordinary frame (retainGpuCopy=false) must keep gpuFrame_ fresh for present() and alphaAt() (OSR-01).
    std::vector<std::uint32_t> freshPixels(w*h,0xd0507090u);
    D3D11_SUBRESOURCE_DATA freshInit{freshPixels.data(),static_cast<UINT>(w*4),0};
    ComPtr<ID3D11Texture2D> freshTex;
    check(SUCCEEDED(device->CreateTexture2D(&desc,&freshInit,&freshTex)));
    ComPtr<IDXGIResource1> freshRes1;
    check(SUCCEEDED(freshTex.As(&freshRes1)));
    HANDLE freshHandle=nullptr;
    check(SUCCEEDED(freshRes1->CreateSharedHandle(nullptr,DXGI_SHARED_RESOURCE_READ,nullptr,&freshHandle)) && freshHandle);
    // Fresh texture created on a separate device must be flushed before cross-device OpenSharedResource read!
    context->Flush();
    check(surface.paintAccelerated(window,false,freshHandle,nullptr,false));
    check(surface.present(window));
    check(surface.alphaAt(100,100)==0xd0);
    // Non-BGRA shared texture must be rejected (OSR-03).
    D3D11_TEXTURE2D_DESC rgbaDesc=desc;
    rgbaDesc.Format=DXGI_FORMAT_R8G8B8A8_UNORM;
    ComPtr<ID3D11Texture2D> rgbaTex;
    check(SUCCEEDED(device->CreateTexture2D(&rgbaDesc,&freshInit,&rgbaTex)));
    ComPtr<IDXGIResource1> rgbaRes1;
    check(SUCCEEDED(rgbaTex.As(&rgbaRes1)));
    HANDLE rgbaHandle=nullptr;
    check(SUCCEEDED(rgbaRes1->CreateSharedHandle(nullptr,DXGI_SHARED_RESOURCE_READ,nullptr,&rgbaHandle)) && rgbaHandle);
    check(!surface.paintAccelerated(window,false,rgbaHandle,nullptr,false));
    CloseHandle(rgbaHandle);
    // Popup geometry-only update & hide (OSR-08).
    surface.popup(true,{10,10,50,50});
    check(surface.paintAccelerated(window,true,handle,nullptr,false));
    surface.popup(true,{24,18,64,58});
    check(surface.present(window));
    surface.popup(false,{});
    // Software paint after accelerated paint at identical dimensions switches cleanly (OSR-06).
    std::vector<std::uint32_t> swPixels(w*h,0xa5112233u);
    check(surface.paint(window,false,swPixels.data(),w,h));
    check(!surface.acceleratedActive());
    check(surface.alphaAt(100,100)==0xa5);
    // Recovery after clear()
    surface.clear();
    check(!surface.acceleratedActive());
    check(surface.paintAccelerated(window,false,handle,nullptr,true));
    check(surface.alphaAt(60,60)==0xc0);
    CloseHandle(freshHandle);
    CloseHandle(handle);
}

int main() {
    checkRegionUpload();
    const auto instance=GetModuleHandleW(nullptr);
    WNDCLASSW type{};type.lpfnWndProc=DefWindowProcW;type.hInstance=instance;type.lpszClassName=L"MusxiCompositionCheck";
    check(RegisterClassW(&type)!=0);
    const auto window=CreateWindowExW(WS_EX_NOREDIRECTIONBITMAP,type.lpszClassName,L"",WS_POPUP,0,0,640,480,nullptr,nullptr,instance,nullptr);
    check(window!=nullptr);
    {
        CompositionSurface surface;
        std::vector<std::uint32_t> pixels(640*480);
        for(int y=0;y<480;++y)std::fill_n(pixels.data()+y*640,640,static_cast<std::uint32_t>(64+y%128)<<24);
        const RECT dirty{57,34,65,38};
        constexpr size_t full=640*480*4;
        PaintSample first;
        check(surface.paint(window,false,pixels.data(),640,480,&first,&dirty));
        check(first.copied==640*480*4 && first.uploaded==first.copied);
        check(first.copyNs>=0 && first.submitNs>=0);
        const auto update=[&](RECT area,size_t expected) {
            PaintSample sample;
            check(surface.paint(window,false,pixels.data(),640,480,&sample,&area));
            check(sample.frameBytes==full && sample.copied==expected && sample.uploaded==expected);
            check(surface.matchesView(pixels.data(),full));
        };
        // Nonzero origins, row stride, varying premultiplied channels and transparent edges.
        for(int y=dirty.top;y<dirty.bottom;++y)for(int x=dirty.left;x<dirty.right;++x)
            pixels[y*640+x]=0x80001000u+(y<<16)+x;
        update(dirty,8*4*4);
        check(surface.alphaAt(57,34)==128 && surface.alphaAt(56,34)==98);
        // A too-small damage report must not leave stale pixels anywhere in the cache.
        for(const auto index:{0,35*640+1,35*640+200,640*480-1}) {
            pixels[index]^=0x01000000u;
            PaintSample missed;
            check(surface.paint(window,false,pixels.data(),640,480,&missed,&dirty));
            check(missed.outside && missed.copied==full && missed.uploaded==full);
            check(surface.matchesView(pixels.data(),full));
        }
        pixels.back()=0;
        update({639,479,640,480},4);
        pixels.front()=0x01010101u;
        update({-1,0,10,10},full);
        update({0,0,0,0},full);
        update({1,1,641,480},full);
        update({0,0,640,480},full);
        surface.popup(true,dirty);
        std::uint32_t popup=0x80123456u;
        check(surface.paint(window,true,&popup,1,1));
        update(dirty,full);
        surface.popup(false,{});
        check(surface.present(window));
        update(dirty,full);
        update(dirty,128);
        surface.invalidateRegion(); // DPI change
        update(dirty,full);
        surface.clear(); // Recreate the device and its surface.
        update(dirty,full);
        update(dirty,128);
        surface.setResizing(true);
        update(dirty,full);
        surface.setBottomAligned(true);
        for(const int height:{400,250,120,250,400,480}) {
            check(SetWindowPos(window,nullptr,0,0,640,height,SWP_NOMOVE|SWP_NOZORDER|SWP_NOACTIVATE)!=FALSE);
            check(surface.present(window));
            check(surface.alphaAt(100,height-20)==64+460%128);
            check(surface.alphaAt(100,0)==64+(480-height)%128);
        }
        check(SetWindowPos(window,nullptr,0,0,640,120,SWP_NOMOVE|SWP_NOZORDER|SWP_NOACTIVATE)!=FALSE);
        std::fill(pixels.begin(),pixels.end(),0xb4000000u);
        // Prepare a fresh expanded frame while the physical window is still compact.
        check(surface.paint(window,false,pixels.data(),640,480));
        check(surface.alphaAt(100,100)==180);
        for(const int height:{250,400,480}) {
            check(SetWindowPos(window,nullptr,0,0,640,height,SWP_NOMOVE|SWP_NOZORDER|SWP_NOACTIVATE)!=FALSE);
            check(surface.present(window));check(surface.alphaAt(100,height-20)==180);
        }
        surface.setBottomAligned(false);surface.setResizing(false);
        check(surface.present(window));
        check(surface.alphaAt(100,100)==180);
        // A stale frame still refreshes the CPU cache but skips the GPU submission.
        PaintSample stale;
        check(surface.paint(window,false,pixels.data(),640,400,&stale));
        check(stale.copied==640*400*4 && stale.uploaded==0 && stale.submitNs==0);
        update(dirty,full);
        check(surface.alphaAt(100,100)==180);
        check(SetWindowPos(window,nullptr,0,0,641,480,SWP_NOMOVE|SWP_NOZORDER|SWP_NOACTIVATE)!=FALSE);
        PaintSample padded;
        check(surface.paint(window,false,pixels.data(),640,480,&padded,&dirty));
        check(padded.copied==full && padded.uploaded==641*480*4);
        check(SetWindowPos(window,nullptr,0,0,640,480,SWP_NOMOVE|SWP_NOZORDER|SWP_NOACTIVATE)!=FALSE);
        update(dirty,full);
        update(dirty,128);
        check(!surface.regionFailed());
        CompositionFault::replaceBitmap(surface);
        pixels[34*640+57]=0x70304050u;
        update(dirty,full);
        check(surface.regionFailed());
        update(dirty,full);
        surface.clear();
        update(dirty,full);
        update(dirty,full);
        check(surface.regionFailed());
    }
    checkScaledFrames(window);
    checkAcceleratedPaint(window);
    DestroyWindow(window);
    UnregisterClassW(type.lpszClassName,instance);
}
