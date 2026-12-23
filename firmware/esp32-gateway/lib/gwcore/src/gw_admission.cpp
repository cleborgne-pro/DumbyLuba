#include "gw_admission.h"

#include <algorithm>

namespace gw {
namespace proto {

Admission::Entry Admission::enter(int id, uint32_t peer) {
  if (current_ != 0) return currentPeer_ == peer ? Entry::WAIT : Entry::BUSY;
  for (const Handshake &h : pending_)
    if (h.peer == peer) return Entry::BUSY;
  if (pending_.size() >= MAX_PENDING) return Entry::BUSY;
  pending_.push_back(Handshake{id, peer});
  return Entry::ADMITTED;
}

bool Admission::claim(int id) {
  const auto it = std::find_if(pending_.begin(), pending_.end(), [id](const Handshake &h) { return h.id == id; });
  if (it == pending_.end()) return current_ == id;
  const uint32_t peer = it->peer;
  pending_.erase(it);
  if (current_ == 0) {
    current_ = id;
    currentPeer_ = peer;
  }
  return current_ == id;
}

void Admission::release(int id) {
  pending_.erase(std::remove_if(pending_.begin(), pending_.end(), [id](const Handshake &h) { return h.id == id; }),
                 pending_.end());
  if (current_ != id) return;
  current_ = 0;
  currentPeer_ = 0;
}

}  // namespace proto
}  // namespace gw
