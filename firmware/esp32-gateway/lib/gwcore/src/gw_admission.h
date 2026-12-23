// Admission of pilot sessions: port of GatewayAdmission (app/.../gateway/GatewaySession.kt). The single pilot place is
// given only to a session that proved the code ([claim]): reserved at the connection, before the challenge, any host
// of the network could keep the pilot (and its STOP) out by connecting again and again without the code (audit of
// 2026-11-05, item 2). Handshakes under way are bounded ([MAX_PENDING], one per address). Not thread-safe: the caller
// holds its own lock.
#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>

namespace gw {
namespace proto {

class Admission {
 public:
  // Handshakes at a time: enough for the pilot beside hosts that connect without the code.
  static constexpr size_t MAX_PENDING = 4;

  enum class Entry {
    ADMITTED,  // handshake registered: challenge, then claim() once the code is proved
    WAIT,      // the same address holds the place: its previous session is ending, retry enter() for a while
    BUSY,      // place held by another address, or too many handshakes: refuse as busy
  };

  // Registers the handshake of session [id] from address [peer] if the place may be given to it.
  Entry enter(int id, uint32_t peer);
  // Code proved by [id]: true if the place is its own (false: another pilot proved its code first).
  bool claim(int id);
  // Session [id] ended (handshake or pilot): frees what it held.
  void release(int id);
  // Session holding the place, 0 if none.
  int current() const { return current_; }
  size_t pending() const { return pending_.size(); }

 private:
  struct Handshake {
    int id;
    uint32_t peer;
  };
  std::vector<Handshake> pending_;
  int current_ = 0;
  uint32_t currentPeer_ = 0;
};

}  // namespace proto
}  // namespace gw
