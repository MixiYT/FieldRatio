package dev.fieldradio;

import java.util.Arrays;
import java.util.List;

enum FrontSound {
    AK47("ak_47", 3, 10), AK12("ak_12", 2, 12), M4("m_4", 2, 12), HK416("hk_416", 2, 12),
    QBZ("qbz_191", 2, 11), MP5("mp_5", 2, 12), VECTOR("vector", 1, 16),
    RPK("rpk", 3, 15), M60("m_60", 3, 14), M2("m_2_hb", 4, 12),
    SVD("svd", 9, 3), AWM("awm", 14, 2), SHOTGUN("m_870", 8, 3), CANNON("plz_05", 14, 2);

    final String id;
    final int cadence;
    final int burstLimit;
    FrontSound(String id, int cadence, int burstLimit) {
        this.id = id;
        this.cadence = cadence;
        this.burstLimit = burstLimit;
    }

    static List<String> ids() { return Arrays.stream(values()).map(weapon -> weapon.id).toList(); }

    static FrontSound byId(String id) {
        return Arrays.stream(values()).filter(weapon -> weapon.id.equals(id)).findFirst().orElse(AK47);
    }
}
