#ifndef _PRIVACY_WALLPAPER_CONFIG_H_
#define _PRIVACY_WALLPAPER_CONFIG_H_

#include <filesystem>
#include <string>

namespace crossdesk {

enum class PrivacyWallpaperFit : int {
  Fill = 0,
  Fit = 1,
  Stretch = 2,
  Center = 3,
};

struct PrivacyWallpaperConfig {
  bool enabled = true;
  // UTF-8 path. Empty or "privacy_wallpaper.png" refers to the built-in default.
  std::string image_path;
  PrivacyWallpaperFit fit = PrivacyWallpaperFit::Fill;
  bool show_branding = false;
  bool show_unlock_hint = false;

  bool operator==(const PrivacyWallpaperConfig& other) const {
    return enabled == other.enabled && image_path == other.image_path &&
           fit == other.fit && show_branding == other.show_branding &&
           show_unlock_hint == other.show_unlock_hint;
  }
  bool operator!=(const PrivacyWallpaperConfig& other) const {
    return !(*this == other);
  }
};

#ifdef _WIN32
inline constexpr const char* kDefaultPrivacyWallpaperFile = "privacy_wallpaper.png";

std::filesystem::path ResolvePrivacyWallpaperImagePath(
    const std::string& image_path, const std::filesystem::path& exe_dir);

bool IsDefaultPrivacyWallpaperPath(
    const std::string& image_path, const std::filesystem::path& exe_dir);

PrivacyWallpaperConfig LoadPrivacyWallpaperConfig(
    const std::filesystem::path& user_cache_dir,
    const std::filesystem::path& exe_dir);

bool SavePrivacyWallpaperConfig(
    const PrivacyWallpaperConfig& config,
    const std::filesystem::path& user_cache_dir,
    const std::filesystem::path& exe_dir);
#endif

}  // namespace crossdesk

#endif  // _PRIVACY_WALLPAPER_CONFIG_H_
