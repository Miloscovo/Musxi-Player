#include <filesystem>
#include <iostream>
#include <stdexcept>
void cefExceptionProbe();
int main() {
    try {cefExceptionProbe();}
    catch(const std::filesystem::filesystem_error& error) {
        if(error.code()!=std::errc::permission_denied)return 1;
        std::cout<<"CEF and Application filesystem exceptions share one ABI: PASS\n";
        return 0;
    }
    catch(...) {return 2;}
    return 3;
}
