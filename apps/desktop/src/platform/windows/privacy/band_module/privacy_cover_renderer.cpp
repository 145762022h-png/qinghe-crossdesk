/*
 * CrossDesk Privacy Window Renderer with Custom Wallpaper Support
 */

#include "privacy_cover_renderer.h"

#include <Windows.h>
#include <objidl.h>

#include <algorithm>
namespace Gdiplus {
using std::max;
using std::min;
}  // namespace Gdiplus
#include <gdiplus.h>

#include <array>
#include <cmath>
#include <cstdint>
#include <cwctype>
#include <string>
#include <vector>

#include "../../../common/input/local_shortcuts.h" 

namespace crossdesk {
namespace {

enum class WallpaperFitMode { Fill, Fit, Stretch, Center };

struct WallpaperConfig {
  bool enabled = false;
  std::wstring image_path;
  WallpaperFitMode fit = WallpaperFitMode::Fill;
  bool show_branding = false;
  bool show_unlock_hint = false;
};

ULONG_PTR g_gdiplus_token = 0;
bool g_gdiplus_ready = false;
WallpaperConfig g_config{};
Gdiplus::Bitmap* g_wallpaper = nullptr;
std::wstring g_loaded_image_path;

constexpr size_t kInstructionLines = 2;
constexpr size_t kBrandLine = kInstructionLines;

struct PaintResources {
  HDC dc;
  int saved;
  HICON logo = nullptr;
  HBRUSH key_fill = nullptr;
  HPEN key_border = nullptr;
  std::array<HFONT, kInstructionLines + 1> fonts{};
  ~PaintResources() {
    if (saved) RestoreDC(dc, saved);
    for (auto font : fonts)
      if (font) DeleteObject(font);
    if (logo) DestroyIcon(logo);
    if (key_fill) DeleteObject(key_fill);
    if (key_border) DeleteObject(key_border);
  }
};

bool Select(HDC dc, HGDIOBJ object) {
  const auto previous = SelectObject(dc, object);
  return previous && previous != HGDI_ERROR;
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

std::wstring Utf8ToWide(const std::string& s) {
  if (s.empty()) return {};
  int needed = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, s.c_str(),
                                   static_cast<int>(s.size()), nullptr, 0);
  UINT cp = CP_UTF8;
  DWORD flags = MB_ERR_INVALID_CHARS;
  if (needed <= 0) {
    cp = CP_ACP;
    flags = 0;
    needed = MultiByteToWideChar(cp, flags, s.c_str(),
                                 static_cast<int>(s.size()), nullptr, 0);
  }
  if (needed <= 0) return {};
  std::wstring out(static_cast<size_t>(needed), L'\0');
  MultiByteToWideChar(cp, flags, s.c_str(), static_cast<int>(s.size()),
                      out.data(), needed);
  return out;
}

std::wstring GetDirectoryFromModule(HINSTANCE module) {
  std::vector<wchar_t> buf(32768);
  DWORD len = GetModuleFileNameW(module, buf.data(),
                                 static_cast<DWORD>(buf.size()));
  if (len == 0 || len >= buf.size()) return {};
  std::wstring full(buf.data(), len);
  const size_t pos = full.find_last_of(L"\\/");
  if (pos == std::wstring::npos) return {};
  return full.substr(0, pos);
}

bool IsAbsoluteWindowsPath(const std::wstring& p) {
  if (p.size() >= 2 &&
      ((p[0] >= L'A' && p[0] <= L'Z') || (p[0] >= L'a' && p[0] <= L'z')) &&
      p[1] == L':')
    return true;
  if (p.size() >= 2 && (p[0] == L'\\' || p[0] == L'/') &&
      (p[1] == L'\\' || p[1] == L'/'))
    return true;
  if (!p.empty() && (p[0] == L'\\' || p[0] == L'/')) return true;
  return false;
}

bool FileExistsW(const std::wstring& path) {
  const DWORD attr = GetFileAttributesW(path.c_str());
  return attr != INVALID_FILE_ATTRIBUTES && !(attr & FILE_ATTRIBUTE_DIRECTORY);
}

bool ReadFileBytes(const std::wstring& path, std::vector<uint8_t>& out,
                   size_t max_bytes) {
  HANDLE file = CreateFileW(
      path.c_str(), GENERIC_READ,
      FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, nullptr,
      OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, nullptr);
  if (file == INVALID_HANDLE_VALUE) return false;
  LARGE_INTEGER size{};
  bool ok = GetFileSizeEx(file, &size) != FALSE && size.QuadPart > 0 &&
            static_cast<uint64_t>(size.QuadPart) <= max_bytes;
  if (ok) {
    out.resize(static_cast<size_t>(size.QuadPart));
    size_t total = 0;
    while (total < out.size()) {
      DWORD chunk = 0;
      const DWORD to_read = static_cast<DWORD>(
          (std::min)(static_cast<size_t>(1048576), out.size() - total));
      if (!ReadFile(file, out.data() + total, to_read, &chunk, nullptr) ||
          chunk == 0) {
        ok = false;
        break;
      }
      total += chunk;
    }
  }
  CloseHandle(file);
  if (!ok) out.clear();
  return ok;
}

Gdiplus::Bitmap* LoadBitmapFromFileNoLock(const std::wstring& path) {
  if (!g_gdiplus_ready || path.empty()) return nullptr;
  std::vector<uint8_t> bytes;
  if (!ReadFileBytes(path, bytes, 64u * 1024u * 1024u)) return nullptr;

  HGLOBAL hmem = GlobalAlloc(GMEM_MOVEABLE, bytes.size());
  if (!hmem) return nullptr;
  void* locked = GlobalLock(hmem);
  if (!locked) {
    GlobalFree(hmem);
    return nullptr;
  }
  memcpy(locked, bytes.data(), bytes.size());
  GlobalUnlock(hmem);
  bytes.clear();

  IStream* stream = nullptr;
  if (FAILED(CreateStreamOnHGlobal(hmem, TRUE, &stream)) || !stream) {
    GlobalFree(hmem);
    return nullptr;
  }

  Gdiplus::Bitmap* decoded = Gdiplus::Bitmap::FromStream(stream, FALSE);
  Gdiplus::Bitmap* detached = nullptr;
  if (decoded && decoded->GetLastStatus() == Gdiplus::Ok) {
    const UINT w = decoded->GetWidth();
    const UINT h = decoded->GetHeight();
    if (w > 0 && h > 0 && w <= 16384 && h <= 16384) {
      detached = new Gdiplus::Bitmap(static_cast<INT>(w), static_cast<INT>(h),
                                     PixelFormat32bppPARGB);
      if (detached && detached->GetLastStatus() == Gdiplus::Ok) {
        Gdiplus::Graphics g(detached);
        g.SetCompositingMode(Gdiplus::CompositingModeSourceCopy);
        g.SetInterpolationMode(Gdiplus::InterpolationModeHighQualityBicubic);
        if (g.DrawImage(decoded, 0, 0, static_cast<INT>(w),
                        static_cast<INT>(h)) != Gdiplus::Ok) {
          delete detached;
          detached = nullptr;
        }
      } else {
        delete detached;
        detached = nullptr;
      }
    }
  }
  delete decoded;
  stream->Release();
  return detached;
}

void ParseIniFile(const std::wstring& ini_path, const std::wstring& dll_dir,
                  WallpaperConfig& cfg) {
  std::vector<uint8_t> raw;
  if (!ReadFileBytes(ini_path, raw, 1024u * 1024u)) return;
  size_t offset = 0;
  if (raw.size() >= 3 && raw[0] == 0xEF && raw[1] == 0xBB && raw[2] == 0xBF)
    offset = 3;
  std::string text(reinterpret_cast<const char*>(raw.data() + offset),
                   raw.size() - offset);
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
      cfg.enabled = ParseBoolValue(val, cfg.enabled);
    } else if (key == "image_path") {
      std::wstring wpath = Utf8ToWide(val);
      if (!wpath.empty() && !IsAbsoluteWindowsPath(wpath) && !dll_dir.empty()) {
        wpath = dll_dir + L"\\" + wpath;
      }
      cfg.image_path = std::move(wpath);
    } else if (key == "fit") {
      const std::string f = ToLowerAscii(val);
      if (f == "fill") cfg.fit = WallpaperFitMode::Fill;
      else if (f == "fit") cfg.fit = WallpaperFitMode::Fit;
      else if (f == "stretch") cfg.fit = WallpaperFitMode::Stretch;
      else if (f == "center") cfg.fit = WallpaperFitMode::Center;
    } else if (key == "show_branding") {
      cfg.show_branding = ParseBoolValue(val, cfg.show_branding);
    } else if (key == "show_unlock_hint") {
      cfg.show_unlock_hint = ParseBoolValue(val, cfg.show_unlock_hint);
    }
  }
}

void FillRoundedBackdrop(Gdiplus::Graphics& g, int x, int y, int w, int h,
                         int radius, Gdiplus::Color color) {
  if (w <= 0 || h <= 0) return;
  const int r = (std::min)(radius, (std::min)(w / 2, h / 2));
  Gdiplus::GraphicsPath path;
  const int d = r * 2;
  if (d > 0) {
    path.AddArc(x, y, d, d, 180, 90);
    path.AddArc(x + w - d, y, d, d, 270, 90);
    path.AddArc(x + w - d, y + h - d, d, d, 0, 90);
    path.AddArc(x, y + h - d, d, d, 90, 90);
    path.CloseFigure();
  } else {
    path.AddRectangle(Gdiplus::Rect(x, y, w, h));
  }
  Gdiplus::SolidBrush brush(color);
  g.SetSmoothingMode(Gdiplus::SmoothingModeAntiAlias);
  g.FillPath(&brush, &path);
}

bool DrawOverlayItems(HDC dc, const RECT& rect, UINT dpi, HINSTANCE module,
                      const wchar_t* unlock_hint, int shortcut,
                      bool draw_branding, bool draw_unlock_hint,
                      bool backdrop_for_wallpaper) {
  if (!draw_branding && !draw_unlock_hint) return true;
  const int width = rect.right - rect.left;
  const int height = rect.bottom - rect.top;
  if (width <= 0 || height <= 0) return false;
  const double scale = (std::min)({dpi / 96.0, width / 960.0, height / 280.0});
  const auto px = [scale](int value) {
    return (std::max)(1, static_cast<int>(value * scale + 0.5));
  };
  const int margin = px(32);
  const int text_width = px(420);
  const int line_gap = px(16);
  PaintResources resources{dc, SaveDC(dc)};
  if (!resources.saved || !SetBkMode(dc, TRANSPARENT)) return false;

  struct Line {
    const wchar_t* text;
    int size;
    int weight;
    COLORREF color;
    RECT bounds{};
  };
  std::array<Line, kInstructionLines + 1> lines{{
      {unlock_hint ? unlock_hint : L"", 17, FW_NORMAL, RGB(210, 216, 224)},
      {L"+", 16, FW_SEMIBOLD, RGB(229, 233, 240)},
      {L" 清禾远控保护中", 29, FW_SEMIBOLD, RGB(255, 255, 255)},
  }};
  if (!backdrop_for_wallpaper) lines[0].color = RGB(166, 174, 186);

  constexpr UINT flags = DT_CENTER | DT_WORDBREAK | DT_NOPREFIX;
  constexpr UINT brand_flags = DT_LEFT | DT_SINGLELINE | DT_NOPREFIX;
  for (size_t i = 0; i < lines.size(); ++i) {
    if (i < kInstructionLines && !draw_unlock_hint) continue;
    if (i == kBrandLine && !draw_branding) continue;
    auto& line = lines[i];
    resources.fonts[i] =
        CreateFontW(-px(line.size), 0, 0, 0, line.weight, FALSE, FALSE, FALSE,
                    DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS,
                    ANTIALIASED_QUALITY, DEFAULT_PITCH, L"Microsoft YaHei UI");
    if (!resources.fonts[i] || !Select(dc, resources.fonts[i])) return false;
    line.bounds = {0, 0, text_width, 0};
    if (!DrawTextW(dc, line.text, -1, &line.bounds,
                   (i == 0 ? flags : brand_flags) | DT_CALCRECT) ||
        line.bounds.right > text_width)
      return false;
  }

  const int logo_size = px(60);
  const int brand_gap = px(8);
  const int brand_width =
      logo_size + brand_gap + static_cast<int>(lines[kBrandLine].bounds.right);
  const int brand_height =
      (std::max)(logo_size, static_cast<int>(lines[kBrandLine].bounds.bottom));
  const int brand_left = rect.left + margin;
  const int brand_bottom = rect.bottom - margin;

  if (draw_branding) {
    if (logo_size <= 0 || brand_height + 2 * margin > height ||
        brand_width + 2 * margin > width) {
      return !backdrop_for_wallpaper ? false : true;
    }
    resources.logo = static_cast<HICON>(LoadImageW(
        module, L"IDI_CROSSDESK_LOGO", IMAGE_ICON, logo_size, logo_size, 0));
    if (!resources.logo) return !backdrop_for_wallpaper ? false : true;

    if (backdrop_for_wallpaper) {
      const int pad_x = px(16);
      const int pad_y = px(10);
      Gdiplus::Graphics g(dc);
      FillRoundedBackdrop(g, brand_left - pad_x,
                          brand_bottom - brand_height - pad_y,
                          brand_width + 2 * pad_x, brand_height + 2 * pad_y,
                          px(14), Gdiplus::Color(168, 10, 14, 20));
    }

    if (!DrawIconEx(dc, brand_left, brand_bottom - logo_size, resources.logo,
                    logo_size, logo_size, 0, nullptr, DI_NORMAL))
      return false;
    const int brand_text_left = brand_left + logo_size + brand_gap;
    const auto& brand = lines[kBrandLine];
    if (!Select(dc, resources.fonts[kBrandLine])) return false;
    RECT brand_bounds{brand_text_left, brand_bottom - brand.bounds.bottom,
                      brand_text_left + brand.bounds.right, brand_bottom};
    SetTextColor(dc, brand.color);
    if (!DrawTextW(dc, brand.text, -1, &brand_bounds, brand_flags)) return false;
  }

  if (!draw_unlock_hint) return true;

  std::vector<std::wstring> keys(1);
  for (char c : shortcuts::Label(shortcut)) {
    if (c == '+') keys.emplace_back();
    else keys.back() += c;
  }
  std::vector<int> key_widths(keys.size());
  const int key_gap = px(28);
  const int key_height = (std::max)(
      px(44), static_cast<int>(lines[1].bounds.bottom) + 2 * px(10));
  int row_width = key_gap * static_cast<int>(keys.size() - 1);
  if (!Select(dc, resources.fonts[1])) return false;
  for (size_t i = 0; i < keys.size(); ++i) {
    SIZE extent{};
    if (!GetTextExtentPoint32W(dc, keys[i].c_str(), static_cast<int>(keys[i].size()), &extent))
      return false;
    key_widths[i] =
        (std::max)(px(48), static_cast<int>(extent.cx) + 2 * px(14));
    row_width += key_widths[i];
  }
  const int content_height =
      static_cast<int>(lines[0].bounds.bottom) + line_gap + key_height;
  const int reserved_footer = draw_branding ? (brand_height + px(32)) : 0;
  const int top = (std::min)(
      static_cast<int>(rect.top) + (height - content_height) / 2,
      brand_bottom - reserved_footer - content_height);
  if (top < rect.top + margin ||
      (std::max)(row_width, text_width) + 2 * margin > width) {
    return !backdrop_for_wallpaper ? false : true;
  }

  if (backdrop_for_wallpaper) {
    const int card_w = (std::max)(row_width, text_width) + 2 * px(28);
    const int card_h = content_height + 2 * px(24);
    const int card_x = rect.left + (width - card_w) / 2;
    const int card_y = top - px(24);
    Gdiplus::Graphics g(dc);
    FillRoundedBackdrop(g, card_x, card_y, card_w, card_h, px(18),
                        Gdiplus::Color(175, 10, 14, 20));
  }

  const int hint_left = rect.left + (width - text_width) / 2;
  RECT hint_bounds{hint_left, top, hint_left + text_width,
                   top + lines[0].bounds.bottom};
  if (!Select(dc, resources.fonts[0])) return false;
  SetTextColor(dc, lines[0].color);
  if (!DrawTextW(dc, lines[0].text, -1, &hint_bounds, flags)) return false;

  resources.key_fill = CreateSolidBrush(RGB(16, 19, 24));
  resources.key_border = CreatePen(PS_SOLID, px(1), RGB(52, 58, 68));
  if (!resources.key_fill || !resources.key_border ||
      !Select(dc, resources.key_fill) || !Select(dc, resources.key_border) ||
      !Select(dc, resources.fonts[1]))
    return false;
  const int key_top = top + static_cast<int>(lines[0].bounds.bottom) + line_gap;
  int left = rect.left + (width - row_width) / 2;
  constexpr UINT key_flags = DT_CENTER | DT_VCENTER | DT_SINGLELINE | DT_NOPREFIX;
  for (size_t i = 0; i < keys.size(); ++i) {
    RECT bounds{left, key_top, left + key_widths[i], key_top + key_height};
    if (!RoundRect(dc, bounds.left, bounds.top, bounds.right, bounds.bottom,
                   px(16), px(16)))
      return false;
    SetTextColor(dc, lines[1].color);
    if (!DrawTextW(dc, keys[i].c_str(), -1, &bounds, key_flags)) return false;
    left += key_widths[i];
    if (i + 1 < keys.size()) {
      RECT plus_bounds{left, key_top, left + key_gap, key_top + key_height};
      SetTextColor(dc, lines[0].color);
      if (!DrawTextW(dc, L"+", -1, &plus_bounds, key_flags)) return false;
      left += key_gap;
    }
  }
  return true;
}

bool DrawWallpaperCover(HDC dc, const RECT& rect, UINT dpi, HINSTANCE module,
                        const wchar_t* unlock_hint, PrivacyCoverStyle style, int shortcut) {
  const int width = rect.right - rect.left;
  const int height = rect.bottom - rect.top;
  if (width <= 0 || height <= 0 || !g_wallpaper) return false;

  HDC mem_dc = CreateCompatibleDC(dc);
  if (!mem_dc) return false;
  HBITMAP mem_bmp = CreateCompatibleBitmap(dc, width, height);
  if (!mem_bmp) {
    DeleteDC(mem_dc);
    return false;
  }
  HGDIOBJ old_bmp = SelectObject(mem_dc, mem_bmp);
  RECT local_rect{0, 0, width, height};
  FillRect(mem_dc, &local_rect, static_cast<HBRUSH>(GetStockObject(BLACK_BRUSH)));

  {
    Gdiplus::Graphics g(mem_dc);
    g.SetInterpolationMode(Gdiplus::InterpolationModeHighQualityBicubic);
    g.SetPixelOffsetMode(Gdiplus::PixelOffsetModeHighQuality);
    g.SetSmoothingMode(Gdiplus::SmoothingModeHighQuality);

    const float img_w = static_cast<float>(g_wallpaper->GetWidth());
    const float img_h = static_cast<float>(g_wallpaper->GetHeight());
    const float dst_w = static_cast<float>(width);
    const float dst_h = static_cast<float>(height);

    float src_x = 0.0f, src_y = 0.0f, src_w = img_w, src_h = img_h;
    float draw_x = 0.0f, draw_y = 0.0f, draw_w = dst_w, draw_h = dst_h;

    switch (g_config.fit) {
      case WallpaperFitMode::Fill: {
        const float scale = (std::max)(dst_w / img_w, dst_h / img_h);
        src_w = dst_w / scale;
        src_h = dst_h / scale;
        src_x = (img_w - src_w) * 0.5f;
        src_y = (img_h - src_h) * 0.5f;
        break;
      }
      case WallpaperFitMode::Fit: {
        const float scale = (std::min)(dst_w / img_w, dst_h / img_h);
        draw_w = img_w * scale;
        draw_h = img_h * scale;
        draw_x = (dst_w - draw_w) * 0.5f;
        draw_y = (dst_h - draw_h) * 0.5f;
        break;
      }
      case WallpaperFitMode::Stretch:
        break;
      case WallpaperFitMode::Center: {
        const float copy_w = (std::min)(img_w, dst_w);
        const float copy_h = (std::min)(img_h, dst_h);
        src_w = copy_w;
        src_h = copy_h;
        draw_w = copy_w;
        draw_h = copy_h;
        if (img_w > dst_w) src_x = (img_w - dst_w) * 0.5f;
        else draw_x = (dst_w - img_w) * 0.5f;
        if (img_h > dst_h) src_y = (img_h - dst_h) * 0.5f;
        else draw_y = (dst_h - img_h) * 0.5f;
        break;
      }
    }

    g.DrawImage(g_wallpaper, Gdiplus::RectF(draw_x, draw_y, draw_w, draw_h),
                src_x, src_y, src_w, src_h, Gdiplus::UnitPixel);
  }

  const bool show_brand =
      g_config.show_branding && style != PrivacyCoverStyle::black;
  const bool show_hint =
      g_config.show_unlock_hint && style == PrivacyCoverStyle::unlock_hint;
  DrawOverlayItems(mem_dc, local_rect, dpi, module, unlock_hint, shortcut,
                   show_brand, show_hint, true);

  const BOOL copied =
      BitBlt(dc, rect.left, rect.top, width, height, mem_dc, 0, 0, SRCCOPY);
  SelectObject(mem_dc, old_bmp);
  DeleteObject(mem_bmp);
  DeleteDC(mem_dc);
  return copied != FALSE;
}

}  // namespace

void LoadWallpaperBitmap(const std::wstring& dll_dir,
                         const std::wstring& requested_path) {
  if (!g_config.enabled || !g_gdiplus_ready) {
    if (g_wallpaper) {
      delete g_wallpaper;
      g_wallpaper = nullptr;
    }
    g_loaded_image_path.clear();
    return;
  }

  std::wstring candidate = requested_path;
  if (candidate.empty()) {
    if (!dll_dir.empty()) candidate = dll_dir + L"\\privacy_wallpaper.png";
  } else if (!IsAbsoluteWindowsPath(candidate) && !dll_dir.empty()) {
    candidate = dll_dir + L"\\" + candidate;
  }

  if (g_wallpaper && !candidate.empty() &&
      _wcsicmp(g_loaded_image_path.c_str(), candidate.c_str()) == 0) {
    return;
  }

  Gdiplus::Bitmap* next = nullptr;
  std::wstring loaded_path;
  if (!candidate.empty() && FileExistsW(candidate)) {
    next = LoadBitmapFromFileNoLock(candidate);
    if (next) loaded_path = candidate;
  }
  if (!next && !dll_dir.empty()) {
    for (const wchar_t* fallback_name :
         {L"privacy_wallpaper.png", L"privacy_wallpaper_cache.png"}) {
      const std::wstring fallback_path = dll_dir + L"\\" + fallback_name;
      if (FileExistsW(fallback_path)) {
        next = LoadBitmapFromFileNoLock(fallback_path);
        if (next) {
          loaded_path = fallback_path;
          break;
        }
      }
    }
  }

  if (g_wallpaper) {
    delete g_wallpaper;
    g_wallpaper = nullptr;
  }
  g_wallpaper = next;
  g_loaded_image_path = std::move(loaded_path);
}

void InitPrivacyWallpaper(HINSTANCE module) {
  ShutdownPrivacyWallpaper();

  Gdiplus::GdiplusStartupInput input;
  if (Gdiplus::GdiplusStartup(&g_gdiplus_token, &input, nullptr) == Gdiplus::Ok) {
    g_gdiplus_ready = true;
  }

  g_config = WallpaperConfig{};
  const std::wstring dll_dir = GetDirectoryFromModule(module);
  if (dll_dir.empty()) return;

  const std::wstring ini_path = dll_dir + L"\\privacy_wallpaper.ini";
  if (FileExistsW(ini_path)) {
    ParseIniFile(ini_path, dll_dir, g_config);
  } else {
    for (const wchar_t* name :
         {L"privacy_wallpaper.png", L"privacy_wallpaper.jpg",
          L"privacy_wallpaper.jpeg", L"privacy_wallpaper.bmp"}) {
      const std::wstring candidate = dll_dir + L"\\" + name;
      if (FileExistsW(candidate)) {
        g_config.enabled = true;
        g_config.image_path = candidate;
        g_config.fit = WallpaperFitMode::Fill;
        break;
      }
    }
  }

  LoadWallpaperBitmap(dll_dir, g_config.image_path);
}

void ApplyPrivacyWallpaperConfig(HINSTANCE module, bool enabled,
                                 const wchar_t* image_path, int fit,
                                 bool show_branding, bool show_unlock_hint) {
  if (!g_gdiplus_ready) {
    Gdiplus::GdiplusStartupInput input;
    if (Gdiplus::GdiplusStartup(&g_gdiplus_token, &input, nullptr) == Gdiplus::Ok) {
      g_gdiplus_ready = true;
    }
  }

  const std::wstring dll_dir = GetDirectoryFromModule(module);
  g_config.enabled = enabled;
  g_config.image_path = image_path ? image_path : L"";
  switch (fit) {
    case 1:
      g_config.fit = WallpaperFitMode::Fit;
      break;
    case 2:
      g_config.fit = WallpaperFitMode::Stretch;
      break;
    case 3:
      g_config.fit = WallpaperFitMode::Center;
      break;
    default:
      g_config.fit = WallpaperFitMode::Fill;
      break;
  }
  g_config.show_branding = show_branding;
  g_config.show_unlock_hint = show_unlock_hint;

  LoadWallpaperBitmap(dll_dir, g_config.image_path);
}

void ShutdownPrivacyWallpaper() {
  if (g_wallpaper) {
    delete g_wallpaper;
    g_wallpaper = nullptr;
  }
  g_loaded_image_path.clear();
  if (g_gdiplus_ready) {
    Gdiplus::GdiplusShutdown(g_gdiplus_token);
    g_gdiplus_token = 0;
    g_gdiplus_ready = false;
  }
  g_config = WallpaperConfig{};
}

bool DrawPrivacyCover(HDC dc, const RECT& rect, UINT dpi, HINSTANCE module,
                      const wchar_t* unlock_hint, PrivacyCoverStyle style, int shortcut) {
  if (style != PrivacyCoverStyle::black && g_config.enabled && g_wallpaper &&
      g_wallpaper->GetWidth() > 0 && g_wallpaper->GetHeight() > 0) {
    if (DrawWallpaperCover(dc, rect, dpi, module, unlock_hint, style, shortcut)) {
      return true;
    }
  }

  if (!FillRect(dc, &rect, static_cast<HBRUSH>(GetStockObject(BLACK_BRUSH))))
    return false;
  const int width = rect.right - rect.left;
  const int height = rect.bottom - rect.top;
  if (width <= 0 || height <= 0) return false;
  if (style == PrivacyCoverStyle::black) return true;
  const bool allow_local_unlock = style == PrivacyCoverStyle::unlock_hint;
  return DrawOverlayItems(dc, rect, dpi, module, unlock_hint, shortcut, true,
                          allow_local_unlock, false);
}

}  // namespace crossdesk
