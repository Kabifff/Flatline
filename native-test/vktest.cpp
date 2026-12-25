// Vulkan host test; works with a software driver such as lavapipe. Writes scene.ppm and rays.ppm.
#include "vkbench.h"
#include <algorithm>
#include <cstdio>
static void save(const char* f, const std::vector<uint8_t>& p, int w, int h) { FILE* o = fopen(f, "wb"); fprintf(o, "P6 %d %d 255\n", w, h); for (size_t i = 0; i < p.size(); i += 4) fwrite(&p[i], 1, 3, o); fclose(o); }
int main() {
    lp::VkBench v; printf("%s  rays=%d  error=[%s]\n", v.device().c_str(), v.hasRayTracing(), v.error().c_str()); if (!v.error().empty()) return 1;
    int bad = 0; auto s = v.capture(false, 960, 540, 12); save("scene.ppm", s, 960, 540); if (v.hasRayTracing()) save("rays.ppm", v.capture(true, 960, 540, 12), 960, 540);
    int64_t n = 0; int64_t e = v.check(7, n) + v.check(8, n); printf("check %lld values, %lld wrong\n", (long long)n, (long long)e); bad += e != 0;
    auto f = v.scene(320, 180, 1500); printf("scene %zu frames\n", f.size()); bad += f.empty();
    if (v.hasRayTracing()) { auto r = v.rayScene(320, 180, 1500); printf("rays %zu frames\n", r.size()); bad += r.empty(); }
    printf("%s\n", bad || !v.error().empty() ? ("FAILED " + v.error()).c_str() : "ALL PASS"); return bad;
}
