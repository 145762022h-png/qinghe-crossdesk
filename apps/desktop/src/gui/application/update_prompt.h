#pragma once

#include <string>

namespace crossdesk {

// One queue for both windows. A manual opening also counts as presentation.
class UpdatePrompt {
 public:
  void Observe(const std::string& version, bool available) {
    pending_ = available && version != prompted_ ? version : std::string{};
  }

  bool pending() const { return !pending_.empty(); }

  template <typename Window>
  void Present(const Window& target) {
    if (!pending()) return;
    target->set_update_open(true);
    prompted_.swap(pending_);
    pending_.clear();
  }

 private:
  std::string pending_, prompted_;
};

}  // namespace crossdesk
