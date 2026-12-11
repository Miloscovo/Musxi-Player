#pragma once
#include "../application/application.hpp"
#include <filesystem>

namespace musxi::cef_adapter {
void initMusicSourceRuntime(const std::filesystem::path& profile);
LibraryReply musicSourceRequest(const std::string& params);
LibraryReply configureMusicSource(const std::string& params,void* owner);
void eraseMusicSourceCredentials(const std::string& id);
}
