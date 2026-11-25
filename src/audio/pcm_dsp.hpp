#pragma once
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <vector>

namespace musxi {
inline float replayGainFactor(double decibels,double peak) {
    if(!std::isfinite(decibels))return 1;
    const double gain=std::pow(10.,std::clamp(decibels,-60.,60.)/20.);
    return static_cast<float>(std::min(gain,std::isfinite(peak) && peak>0?1./peak:1.));
}

using EqualizerGains=std::array<int,3>;
inline std::uint32_t packEqualizer(EqualizerGains gains) {
    std::uint32_t packed=0;
    for(unsigned i=0;i<gains.size();++i)packed|=std::uint32_t(std::clamp(gains[i],-12,12)&255)<<(8*i);
    return packed;
}

class PcmEqualizer {
    struct Coefficients {double b0=1,b1=0,b2=0,a1=0,a2=0;};
    struct Memory {double z1=0,z2=0;};
    std::array<Coefficients,3> bands_{};
    std::vector<std::array<Memory,3>> channels_;
    std::uint32_t parameters_=0;
    int rate_=0;
public:
    void prepare(int rate,int channels) {
        rate_=rate;channels_.assign(channels,{});parameters_=0;
    }
    void reset() {std::fill(channels_.begin(),channels_.end(),std::array<Memory,3>{});}
    void update(std::uint32_t parameters) {
        if(parameters!=parameters_) {
            parameters_=parameters;reset();
            constexpr double centers[]{100.,1000.,6000.};
            for(unsigned i=0;i<bands_.size();++i) {
                int db=(parameters>>(8*i))&255;
                if(db>=128)db-=256;
                const double w=2.*3.14159265358979323846*centers[i]/rate_;
                if(!db || w>=3.14159265358979323846){bands_[i]={};continue;}
                const double amplitude=std::pow(10.,db/40.),alpha=std::sin(w)/2.;
                const double a0=1.+alpha/amplitude,mid=-2.*std::cos(w)/a0;
                bands_[i]={(1.+alpha*amplitude)/a0,mid,(1.-alpha*amplitude)/a0,mid,(1.-alpha/amplitude)/a0};
            }
        }
    }
    void process(float* output,const float* input,std::size_t count,float gain,std::uint32_t parameters) {
        for(std::size_t frame=0;frame<count;frame+=channels_.size())for(std::size_t c=0;c<channels_.size();++c) {
            double sample=std::isfinite(input[frame+c])?double(input[frame+c])*gain:0.;
            if(parameters)for(std::size_t band=0;band<bands_.size();++band) {
                const auto& b=bands_[band];auto& m=channels_[c][band];
                const double filtered=b.b0*sample+m.z1;
                m.z1=b.b1*sample-b.a1*filtered+m.z2;m.z2=b.b2*sample-b.a2*filtered;
                sample=filtered;
            }
            output[frame+c]=static_cast<float>(sample);
        }
    }
};
}
