#ifndef _QINGHE_ENTERPRISE_H_
#define _QINGHE_ENTERPRISE_H_

// Single source of truth for QingHe HuiChuang Enterprise builds.
// To migrate from direct IP to a domain later, update kQingHeSignalHost / kQingHeSignalPort
// and rebuild; keep the root CA cert / HTTPS config aligned with the server.

namespace crossdesk::enterprise {

inline constexpr char kQingHeAppName[] = "清禾远控";
inline constexpr wchar_t kQingHeAppNameW[] = L"清禾远控";
inline constexpr char kQingHeCompanyName[] = "清禾汇创科技有限公司";
inline constexpr char kQingHeServerLabel[] = "清禾汇创专网";
inline constexpr char kQingHeSignalHost[] = "remote.4qi.cn";
inline constexpr int kQingHeSignalPort = 9090;
inline constexpr char kQingHeSignalPortStr[] = "9090";
inline constexpr char kQingHeUpdateHost[] = "remote.4qi.cn";
inline constexpr char kQingHeDownloadOrigin[] = "https://remote.4qi.cn/files";
inline constexpr char kQingHeWebsiteUrl[] = "https://remote.4qi.cn/";
inline constexpr char kQingHeUpdatePublicKey[] =
    "409287313f3f2aa5c9c7503be32daf7d45ef4e828bf481b51dd27368c7ea4f58";

inline bool IsBlockedPublicServerHost(const char* host) {
  if (!host || host[0] == '\0') return true;
  // Simple ASCII case-insensitive match for api.crossdesk.cn
  const char* target = "api.crossdesk.cn";
  for (int i = 0;; ++i) {
    unsigned char a = static_cast<unsigned char>(host[i]);
    unsigned char b = static_cast<unsigned char>(target[i]);
    if (a >= 'A' && a <= 'Z') a = static_cast<unsigned char>(a - 'A' + 'a');
    if (a != b) return false;
    if (b == '\0') return true;
  }
}

}  // namespace crossdesk::enterprise

#endif  // _QINGHE_ENTERPRISE_H_
