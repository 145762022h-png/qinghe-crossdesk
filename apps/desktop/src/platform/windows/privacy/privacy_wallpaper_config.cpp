#include "privacy_wallpaper_config.h"

#include <Windows.h>

#include <algorithm>
#include <cstdint>
#include <fstream>
#include <string>
#include <vector>

namespace crossdesk {
namespace {

constexpr wchar_t kWallpaperIniName[] = L"privacy_wallpaper.ini";

std::filesystem::path PathFromUtf8Local(const std::string& value) {
  if (value.empty()) return {};
  int needed = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, value.data(),
                                   static_cast<int>(value.size()), nullptr, 0);
  UINT cp = CP_UTF8;
  DWORD flags = MB_ERR_INVALID_CHARS;
  if (needed <= 0) {
    cp = CP_ACP;
    flags = 0;
    needed = MultiByteToWideChar(cp, flags, value.data(),
                                 static_cast<int>(value.size()), nullptr, 0);
  }
  if (needed <= 0) return {};
  std::wstring wide(static_cast<size_t>(needed), L'\0');
  MultiByteToWideChar(cp, flags, value.data(), static_cast<int>(value.size()),
                      wide.data(), needed);
  return std::filesystem::path(std::move(wide));
}

std::string PathToUtf8Local(const std::filesystem::path& path) {
  const std::wstring wide = path.wstring();
  if (wide.empty()) return {};
  const int needed = WideCharToMultiByte(
      CP_UTF8, 0, wide.data(), static_cast<int>(wide.size()), nullptr, 0,
      nullptr, nullptr);
  if (needed <= 0) return {};
  std::string utf8(static_cast<size_t>(needed), '\0');
  WideCharToMultiByte(CP_UTF8, 0, wide.data(), static_cast<int>(wide.size()),
                      utf8.data(), needed, nullptr, nullptr);
  return utf8;
}

std::string TrimAscii(std::string s) {
  const auto is_space = [](unsigned char c) {
    return c == ' ' || c == '\t' || c == '\r' || c == '\n';
  };
  while (!s.empty() && is_space(static_cast<unsigned char>(s.front())))
    s.erase(s.begin());
  while (!s.empty() && is_space(static_cast<unsigned char>(s.back())))
    s.pop_back();
  return s;
}

std::string StripQuotes(std::string s) {
  s = TrimAscii(std::move(s));
  if (s.size() >= 2 &&
      ((s.front() == '"' && s.back() == '"') ||
       (s.front() == '\'' && s.back() == '\''))) {
    return s.substr(1, s.size() - 2);
  }
  return s;
}

std::string ToLowerAscii(std::string s) {
  for (char& ch : s) {
    if (ch >= 'A' && ch <= 'Z') ch = static_cast<char>(ch - 'A' + 'a');
  }
  return s;
}

bool ParseBoolValue(const std::string& val, bool default_val) {
  const std::string lower = ToLowerAscii(StripQuotes(val));
  if (lower == "1" || lower == "true" || lower == "yes" || lower == "on")
    return true;
  if (lower == "0" || lower == "false" || lower == "no" || lower == "off")
    return false;
  return default_val;
}

const char* FitToString(PrivacyWallpaperFit fit) {
  switch (fit) {
    case PrivacyWallpaperFit::Fill:
      return "fill";
    case PrivacyWallpaperFit::Fit:
      return "fit";
    case PrivacyWallpaperFit::Stretch:
      return "stretch";
    case PrivacyWallpaperFit::Center:
      return "center";
  }
  return "fill";
}

PrivacyWallpaperFit ParseFit(const std::string& value) {
  const std::string lower = ToLowerAscii(StripQuotes(value));
  if (lower == "fit") return PrivacyWallpaperFit::Fit;
  if (lower == "stretch") return PrivacyWallpaperFit::Stretch;
  if (lower == "center") return PrivacyWallpaperFit::Center;
  return PrivacyWallpaperFit::Fill;
}

bool IsRegularFile(const std::filesystem::path& path) {
  std::error_code ec;
  return !path.empty() && std::filesystem::is_regular_file(path, ec) && !ec;
}

bool IsAbsoluteUtf8Path(const std::string& value) {
  if (value.size() >= 2 &&
      ((value[0] >= 'A' && value[0] <= 'Z') ||
       (value[0] >= 'a' && value[0] <= 'z')) &&
      value[1] == ':') {
    return true;
  }
  if (value.size() >= 2 && (value[0] == '\\' || value[0] == '/') &&
      (value[1] == '\\' || value[1] == '/')) {
    return true;
  }
  if (!value.empty() && (value[0] == '\\' || value[0] == '/')) {
    return true;
  }
  return false;
}

bool ParseIniFile(const std::filesystem::path& ini_path,
                  PrivacyWallpaperConfig& config) {
  std::ifstream input(ini_path, std::ios::binary);
  if (!input) return false;
  std::string text((std::istreambuf_iterator<char>(input)),
                   std::istreambuf_iterator<char>());
  if (text.size() >= 3 && static_cast<unsigned char>(text[0]) == 0xEF &&
      static_cast<unsigned char>(text[1]) == 0xBB &&
      static_cast<unsigned char>(text[2]) == 0xBF) {
    text.erase(0, 3);
  }

  // Match the renderer defaults for existing INI files without extra keys.
  config = PrivacyWallpaperConfig{};
  config.enabled = false;
  config.show_branding = false;
  config.show_unlock_hint = false;

  size_t pos = 0;
  while (pos < text.size()) {
    size_t end = text.find('\n', pos);
    if (end == std::string::npos) end = text.size();
    std::string line = TrimAscii(text.substr(pos, end - pos));
    pos = end + 1;
    if (line.empty() || line[0] == '#' || line[0] == ';' || line[0] == '[')
      continue;
    const size_t eq = line.find('=');
    if (eq == std::string::npos) continue;
    const std::string key = ToLowerAscii(TrimAscii(line.substr(0, eq)));
    const std::string val = StripQuotes(line.substr(eq + 1));
    if (key == "enabled") {
      config.enabled = ParseBoolValue(val, config.enabled);
    } else if (key == "image_path") {
      config.image_path = val;
    } else if (key == "fit") {
      config.fit = ParseFit(val);
    } else if (key == "show_branding") {
      config.show_branding = ParseBoolValue(val, config.show_branding);
    } else if (key == "show_unlock_hint") {
      config.show_unlock_hint = ParseBoolValue(val, config.show_unlock_hint);
    }
  }
  return true;
}

bool WriteFileAtomic(const std::filesystem::path& target_path,
                     const std::string& content) {
  std::error_code ec;
  const auto parent = target_path.parent_path();
  if (!parent.empty()) {
    std::filesystem::create_directories(parent, ec);
    if (ec) return false;
  }
  const auto temp_path =
      parent / (target_path.filename().wstring() + L".tmp");
  HANDLE file = CreateFileW(temp_path.c_str(), GENERIC_WRITE, 0, nullptr,
                            CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
  if (file == INVALID_HANDLE_VALUE) return false;

  DWORD total = 0;
  bool ok = true;
  while (total < content.size()) {
    DWORD written = 0;
    const DWORD to_write = static_cast<DWORD>(content.size() - total);
    if (!WriteFile(file, content.data() + total, to_write, &written, nullptr) ||
        written == 0) {
      ok = false;
      break;
    }
    total += written;
  }
  if (ok) FlushFileBuffers(file);
  CloseHandle(file);

  if (!ok ||
      !MoveFileExW(temp_path.c_str(), target_path.c_str(),
                   MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH)) {
    DeleteFileW(temp_path.c_str());
    return false;
  }
  return true;
}

std::string SerializeIni(const PrivacyWallpaperConfig& config) {
  const std::string path =
      config.image_path.empty() ? kDefaultPrivacyWallpaperFile : config.image_path;
  std::string out;
  out.reserve(path.size() + 128);
  out += "[Wallpaper]\r\n";
  out += config.enabled ? "enabled=1\r\n" : "enabled=0\r\n";
  out += "image_path=";
  out += path;
  out += "\r\n";
  out += "fit=";
  out += FitToString(config.fit);
  out += "\r\n";
  out += config.show_branding ? "show_branding=1\r\n" : "show_branding=0\r\n";
  out += config.show_unlock_hint ? "show_unlock_hint=1\r\n" : "show_unlock_hint=0\r\n";
  return out;
}

}  // namespace

std::filesystem::path ResolvePrivacyWallpaperImagePath(
    const std::string& image_path, const std::filesystem::path& exe_dir) {
  const std::string trimmed = StripQuotes(image_path);
  if (trimmed.empty()) {
    if (exe_dir.empty()) return {};
    const auto fallback = exe_dir / kDefaultPrivacyWallpaperFile;
    return IsRegularFile(fallback) ? fallback : std::filesystem::path{};
  }
  if (IsAbsoluteUtf8Path(trimmed)) {
    return PathFromUtf8Local(trimmed);
  }
  if (exe_dir.empty()) return PathFromUtf8Local(trimmed);
  return exe_dir / PathFromUtf8Local(trimmed);
}

bool IsDefaultPrivacyWallpaperPath(const std::string& image_path,
                                   const std::filesystem::path& exe_dir) {
  const std::string trimmed = StripQuotes(image_path);
  if (trimmed.empty()) return true;
  if (ToLowerAscii(trimmed) == kDefaultPrivacyWallpaperFile) return true;
  if (exe_dir.empty()) return false;
  std::error_code ec1, ec2;
  const auto resolved = ResolvePrivacyWallpaperImagePath(trimmed, exe_dir);
  const auto built_in = exe_dir / kDefaultPrivacyWallpaperFile;
  if (std::filesystem::equivalent(resolved, built_in, ec1) && !ec1) {
    return true;
  }
  const auto norm_resolved =
      std::filesystem::weakly_canonical(resolved, ec1);
  const auto norm_default =
      std::filesystem::weakly_canonical(built_in, ec2);
  return !ec1 && !ec2 &&
         _wcsicmp(norm_resolved.c_str(), norm_default.c_str()) == 0;
}

PrivacyWallpaperConfig LoadPrivacyWallpaperConfig(
    const std::filesystem::path& user_cache_dir,
    const std::filesystem::path& exe_dir) {
  PrivacyWallpaperConfig config{};

  if (!user_cache_dir.empty()) {
    const auto user_ini = user_cache_dir / kWallpaperIniName;
    if (IsRegularFile(user_ini) && ParseIniFile(user_ini, config)) {
      return config;
    }
  }

  if (!exe_dir.empty()) {
    const auto exe_ini = exe_dir / kWallpaperIniName;
    if (IsRegularFile(exe_ini) && ParseIniFile(exe_ini, config)) {
      return config;
    }
    for (const wchar_t* name :
         {L"privacy_wallpaper.png", L"privacy_wallpaper.jpg",
          L"privacy_wallpaper.jpeg", L"privacy_wallpaper.bmp"}) {
      const auto candidate = exe_dir / name;
      if (IsRegularFile(candidate)) {
        config.enabled = true;
        config.image_path = PathToUtf8Local(std::filesystem::path(name));
        config.fit = PrivacyWallpaperFit::Fill;
        config.show_branding = false;
        config.show_unlock_hint = false;
        return config;
      }
    }
  }

  config.enabled = false;
  config.image_path.clear();
  config.fit = PrivacyWallpaperFit::Fill;
  config.show_branding = false;
  config.show_unlock_hint = false;
  return config;
}

bool SavePrivacyWallpaperConfig(const PrivacyWallpaperConfig& config,
                                const std::filesystem::path& user_cache_dir,
                                const std::filesystem::path& exe_dir) {
  if (user_cache_dir.empty()) return false;
  const std::string content = SerializeIni(config);
  if (!WriteFileAtomic(user_cache_dir / kWallpaperIniName, content)) {
    return false;
  }
  // Best-effort sync beside the executable so legacy tools stay aligned.
  // Non-admin installs under Program Files simply ignore write denial here.
  if (!exe_dir.empty()) {
    WriteFileAtomic(exe_dir / kWallpaperIniName, content);
  }
  return true;
}

}  // namespace crossdesk
