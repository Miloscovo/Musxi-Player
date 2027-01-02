#pragma once
#include <windows.h>
#include "overlay_pixels.hpp"
#include <d3d11.h>
#include <dcomp.h>
#include <wrl/client.h>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <vector>
#include <algorithm>
#include <cmath>
#include <chrono>

// Optional main-view smoke counters. Durations measure CPU-side calls only.
struct PaintSample {
    bool outside=false;
    using Clock=std::chrono::steady_clock;
    std::int64_t timeMs=0,copyNs=0,submitNs=0;
    std::size_t frameBytes=0,copied=0,uploaded=0,boundsBytes=0;
};

// BeginDraw returns the destination origin. Source pitch stays the full BGRA row.
inline void uploadCompositionPixels(ID3D11DeviceContext* context,ID3D11Texture2D* texture,
    const std::uint8_t* pixels,int canvasWidth,RECT area,POINT offset) {
    const D3D11_BOX box{static_cast<UINT>(offset.x),static_cast<UINT>(offset.y),0,
        static_cast<UINT>(offset.x+area.right-area.left),static_cast<UINT>(offset.y+area.bottom-area.top),1};
    pixels+=(static_cast<size_t>(area.top)*canvasWidth+area.left)*4;
    context->UpdateSubresource(texture,0,&box,pixels,static_cast<UINT>(canvasWidth*4),0);
}

// Premultiplied CEF BGRA is uploaded unchanged. DirectComposition preserves
// per-pixel alpha without making transparent areas pass mouse input through.
class CompositionSurface {
    template<class T> using Ptr=Microsoft::WRL::ComPtr<T>;
public:
    bool regionFailed() const {return regionFailed_;}
    void invalidateRegion() {regionReady_=false;}
    void setResizing(bool resizing) {if(resizing_!=resizing)invalidateRegion();resizing_=resizing;}
    void setBottomAligned(bool aligned) {if(bottomAligned_!=aligned)invalidateRegion();bottomAligned_=aligned;}
    int alphaAt(int x,int y) const {
        y+=viewOffsetY_;
        if((surfaceWidth_!=width_ || surfaceHeight_!=height_) && !combined_.empty()) {
            if(x<0 || y<0 || x>=surfaceWidth_ || y>=surfaceHeight_)return -1;
            return combined_[(static_cast<size_t>(y)*surfaceWidth_+x)*4+3];
        }
        if(x<0 || y<0 || x>=width_ || y>=height_ || view_.empty())return -1;
        return view_[(static_cast<size_t>(y)*width_+x)*4+3];
    }
private:
    bool unchangedOutside(const void* pixels,const RECT& area) const {
        const auto source=static_cast<const std::uint8_t*>(pixels);
        const auto stride=static_cast<size_t>(width_)*4;
        const auto same=[&](size_t pos,size_t bytes) {
            return !std::memcmp(view_.data()+pos,source+pos,bytes);
        };
        if(!same(0,stride*area.top) || !same(stride*area.bottom,stride*(height_-area.bottom)))return false;
        for(int y=area.top;y<area.bottom;++y)
            if(!same(stride*y,area.left*4) || !same(stride*y+area.right*4,(width_-area.right)*4))return false;
        return true;
    }
public:
    bool matchesView(const void* pixels,std::size_t bytes) const {
        return bytes==view_.size() && std::memcmp(view_.data(),pixels,bytes)==0;
    }
    void clear() {
        invalidateRegion();
        if(target_)target_->SetRoot(nullptr);
        if(composition_)composition_->Commit();
        bitmap_.Reset();visual_.Reset();target_.Reset();composition_.Reset();context_.Reset();device_.Reset();
        view_.clear();popup_.clear();combined_.clear();width_=height_=surfaceWidth_=surfaceHeight_=0;
        bottomAligned_=false;viewOffsetY_=0;contentDirty_=true;
    }
    void popup(bool visible,RECT rect) {invalidateRegion();popupVisible_=visible;popupRect_=rect;if(!visible)popup_.clear();contentDirty_=true;}
    bool paint(HWND window,bool popup,const void* pixels,int width,int height,PaintSample* sample=nullptr,const RECT* dirty=nullptr) {
        const bool ready=regionReady_;
        invalidateRegion();
        if(width<=0 || height<=0 || width>16384 || height>16384)return false;
        contentDirty_=true;
        const auto size=static_cast<size_t>(width)*height*4;
        RECT client{};
        bool partial=dirty && !regionFailed_ && ready && !popup && !popupVisible_ && !bottomAligned_ && !resizing_ &&
            width==width_ && height==height_ && bitmap_ && !IsIconic(window) &&
            GetClientRect(window,&client) && client.right==width && client.bottom==height &&
            dirty->left>=0 && dirty->top>=0 && dirty->right<=width && dirty->bottom<=height &&
            !IsRectEmpty(dirty) && !EqualRect(dirty,&client);
        if(popup) {popup_.resize(size);std::memcpy(popup_.data(),pixels,size);popupWidth_=width;popupHeight_=height;}
        else {
            if(width!=width_ || height!=height_) {width_=width;height_=height;bitmap_.Reset();popup_.clear();view_.resize(size);}
            const auto start=sample?PaintSample::Clock::now():PaintSample::Clock::time_point{};
            // Large dirty regions (>= 60% of viewport) cost less to copy directly than memcmp+copy.
            if(partial) {
                const auto dirtyArea=static_cast<std::size_t>(dirty->right-dirty->left)*static_cast<std::size_t>(dirty->bottom-dirty->top);
                const auto frameArea=static_cast<std::size_t>(width)*static_cast<std::size_t>(height);
                if(dirtyArea*5>=frameArea*3)partial=false;
            }
            // A CEF frame can change pixels outside its advertised damage.
            if(partial && !unchangedOutside(pixels,*dirty)) {
                partial=false;
                if(sample)sample->outside=true;
            }
            if(partial) {
                const auto rowBytes=(dirty->right-dirty->left)*4;
                for(int y=dirty->top;y<dirty->bottom;++y) {
                    const auto pos=(static_cast<size_t>(y)*width+dirty->left)*4;
                    std::memcpy(view_.data()+pos,static_cast<const std::uint8_t*>(pixels)+pos,rowBytes);
                }
            } else std::memcpy(view_.data(),pixels,size);
            if(sample) {
                sample->copyNs=std::chrono::duration_cast<std::chrono::nanoseconds>(PaintSample::Clock::now()-start).count();
                sample->frameBytes=size;
                sample->copied=partial?static_cast<size_t>(dirty->right-dirty->left)*(dirty->bottom-dirty->top)*4:size;
            }
        }
        if(presentFrame(window,sample,partial?dirty:nullptr,!popup))return true;
        if(!partial)return false;
        // Latch through clear()/device recovery: do not retry a failing driver every frame.
        regionFailed_=true;
        bitmap_.Reset();
        return paint(window,false,pixels,width,height,sample);
    }
    bool present(HWND window) {
        invalidateRegion();
        return presentFrame(window,nullptr,nullptr,false);
    }
private:
    bool presentFrame(HWND window,PaintSample* sample,const RECT* dirty,bool mainFrame) {
        if(view_.empty() || IsIconic(window))return true;
        RECT rect{};GetClientRect(window,&rect);
        // CEF sizes frames from rounded DIPs, so fractional scales (150%) can
        // differ from the client by a pixel or two. Only skip stale resize frames.
        const int slack=MulDiv(2,GetDpiForWindow(window),96);
        if(!resizing_ && (std::abs(rect.right-width_)>slack || std::abs(rect.bottom-height_)>slack))return true;
        if(!composition_ && !initialize(window))return false;
        const int canvasWidth=bottomAligned_?width_:std::max(1L,rect.right),canvasHeight=bottomAligned_?height_:std::max(1L,rect.bottom);
        viewOffsetY_=bottomAligned_?std::max(0L,height_-rect.bottom):0;
        if(FAILED(visual_->SetOffsetY(static_cast<float>(-viewOffsetY_))))return false;
        if(bottomAligned_ && !contentDirty_ && bitmap_)return SUCCEEDED(composition_->Commit());
        if(canvasWidth!=surfaceWidth_ || canvasHeight!=surfaceHeight_)bitmap_.Reset();
        if(!bitmap_) {
            if(FAILED(composition_->CreateSurface(canvasWidth,canvasHeight,DXGI_FORMAT_B8G8R8A8_UNORM,DXGI_ALPHA_MODE_PREMULTIPLIED,&bitmap_)) ||
               FAILED(visual_->SetContent(bitmap_.Get())))return false;
            surfaceWidth_=canvasWidth;surfaceHeight_=canvasHeight;
        }
        // Clip the frozen viewport at original scale; extend its clear title-bar background, including alpha.
        const std::uint8_t* pixels=view_.data();
        const bool padded=canvasWidth!=width_ || canvasHeight!=height_;
        if(padded) {
            combined_.resize(static_cast<size_t>(canvasWidth)*canvasHeight*4);
            copyResizingWindowPixels(combined_.data(),canvasWidth,canvasHeight,view_.data(),width_,height_,
                MulDiv(20,GetDpiForWindow(window),96),MulDiv(16,GetDpiForWindow(window),96));
            pixels=combined_.data();
        }
        if(popupVisible_ && !popup_.empty()) {
            if(!padded)combined_=view_;
            for(int y=0;y<popupHeight_;++y)for(int x=0;x<popupWidth_;++x) {
                const int dx=popupRect_.left+x,dy=popupRect_.top+y;
                if(dx<0 || dy<0 || dx>=canvasWidth || dy>=canvasHeight)continue;
                const auto source=popup_.data()+(static_cast<size_t>(y)*popupWidth_+x)*4;
                auto destination=combined_.data()+(static_cast<size_t>(dy)*canvasWidth+dx)*4;
                for(int channel=0;channel<4;++channel)
                    destination[channel]=static_cast<std::uint8_t>(source[channel]+destination[channel]*(255-source[3])/255);
            }
            pixels=combined_.data();
        }
        Ptr<IDXGISurface> drawing;POINT offset{};
        const auto start=sample?PaintSample::Clock::now():PaintSample::Clock::time_point{};
        if(padded)dirty=nullptr;
        const RECT area=dirty?*dirty:RECT{0,0,canvasWidth,canvasHeight};
        if(FAILED(bitmap_->BeginDraw(dirty,IID_PPV_ARGS(&drawing),&offset)))return false;
        Ptr<ID3D11Texture2D> texture;
        const auto result=drawing.As(&texture);
        if(SUCCEEDED(result)) {
            uploadCompositionPixels(context_.Get(),texture.Get(),pixels,canvasWidth,area,offset);
            context_->Flush();
        }
        const auto ended=bitmap_->EndDraw();
        if(FAILED(result) || FAILED(ended) || FAILED(device_->GetDeviceRemovedReason()))return false;
        if(FAILED(composition_->Commit()))return false;
        if(sample) {
            sample->submitNs=std::chrono::duration_cast<std::chrono::nanoseconds>(PaintSample::Clock::now()-start).count();
            sample->uploaded=static_cast<size_t>(area.right-area.left)*(area.bottom-area.top)*4;
        }
        regionReady_=mainFrame && !padded && !popupVisible_ && !resizing_ && !bottomAligned_;
        contentDirty_=false;return true;
    }
    bool initialize(HWND window) {
        auto result=D3D11CreateDevice(nullptr,D3D_DRIVER_TYPE_HARDWARE,nullptr,D3D11_CREATE_DEVICE_BGRA_SUPPORT,
            nullptr,0,D3D11_SDK_VERSION,&device_,nullptr,&context_);
        if(FAILED(result))result=D3D11CreateDevice(nullptr,D3D_DRIVER_TYPE_WARP,nullptr,D3D11_CREATE_DEVICE_BGRA_SUPPORT,
            nullptr,0,D3D11_SDK_VERSION,&device_,nullptr,&context_);
        Ptr<IDXGIDevice> dxgi;
        if(FAILED(result) || FAILED(device_.As(&dxgi)) ||
            FAILED(DCompositionCreateDevice(dxgi.Get(),IID_PPV_ARGS(&composition_))) ||
            FAILED(composition_->CreateTargetForHwnd(window,TRUE,&target_)) ||
            FAILED(composition_->CreateVisual(&visual_)) || FAILED(target_->SetRoot(visual_.Get()))) {
            clear();return false;
        }
        return true;
    }
#ifdef MUSXI_COMPOSITION_TEST
    friend struct CompositionFault;
#endif
    Ptr<ID3D11Device> device_;Ptr<ID3D11DeviceContext> context_;
    Ptr<IDCompositionDevice> composition_;Ptr<IDCompositionTarget> target_;
    Ptr<IDCompositionVisual> visual_;Ptr<IDCompositionSurface> bitmap_;
    int width_=0,height_=0,popupWidth_=0,popupHeight_=0;bool popupVisible_=false;RECT popupRect_{};
    int surfaceWidth_=0,surfaceHeight_=0;
    bool resizing_=false,regionReady_=false,regionFailed_=false;
    bool bottomAligned_=false,contentDirty_=true;
    int viewOffsetY_=0;
    std::vector<std::uint8_t> view_,popup_,combined_;
};
