package dev.vector.ci

// Only verified artifacts are excluded. A new release goes through the smoke test again.
internal val unsupportedArtifacts = mapOf(
    // InteractiveChat 2026.1.3.0
    "8a3bfee932e3b08a5f0c0cf1623520c4740d18d7cf32f4e1b039fa008d98c2ecb1401c03a0337a2a619ea8ee1313fb72c6d16b603a4069cbfe6995752703ac8f" to
        "requires Velocity's internal MinecraftPacket class",
    // PacketEvents 2.14.0
    "0a09d5d11907646cbc21f96a1db43f60b27fe5a582a69e425953e7c2905d37829dcc0ff4a48a274b949ca6692200e2586fd6003f80b80b018c404927eebb55b6" to
        "reflects into Velocity's internal ConnectedPlayer and VelocityServerConnection classes",
    // Raknetify 0.1.0+alpha.5.196
    "c6156e791310b23ca6d5380c97947e7b4e1189c88f65759f9137cc5a9c554d2113a55a979c34623db47d006a0a690e7fd756f33b62ab1013790200554f585e62" to
        "requires Velocity's internal EncryptionUtils and PluginMessagePacket classes",
    // TAB 6.2.1
    "146fff1d94506459b32532d707f11e544da448b7dbfcb16c7a9a4fb91db7be8be272b275f3315e4c2122529a3ac30ccc344654fc013303615679d6a90207b41c" to
        "requires Velocity's internal BossBarManager class",
    // Vane Velocity 1.23.0
    "ab1a10f61634bd8f958e73b33ef69c2e678cebf5d74bb4f4b6b0b0b58ddc739a390ed9319c793dad087c020d5920203cdcf225bb7091115c0f0bb73114edb51b" to
        "requires Velocity's internal ConnectionManager class",
    // ViaVersion 5.12.3-SNAPSHOT
    "e664c027cf6172783bfba7119f2663a1a2a5f57a9949128d29fe448d53f3a8b2baa51e44abbabec1eec9c5dd5c192779b0a04cf088f378bcce0ecdab42212f1f" to
        "reflects into Velocity's internal VelocityConfiguration class",
)
