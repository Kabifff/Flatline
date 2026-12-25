// Off-screen Vulkan tests: rasterised scene, ray tracing, and a compute check with known answers.
#pragma once
#include <cstdint>
#include <memory>
#include <string>
#include <vector>
namespace lp {
struct VkImpl;
class VkBench {
public:
    VkBench(); ~VkBench();
    /** Empty when ready; otherwise why Vulkan can't be used. */
    const std::string& error() const { return err; }
    const std::string& device() const { return name; }
    bool hasRayTracing() const { return rays; }
    /** Seconds per frame, or empty on failure or when cancelled. */
    std::vector<double> scene(int w, int h, int ms) { return run(false, w, h, ms, nullptr); }
    std::vector<double> rayScene(int w, int h, int ms) { return run(true, w, h, ms, nullptr); }
    /** Draws one frame and returns it as RGBA. For tests. */
    std::vector<uint8_t> capture(bool rayTraced, int w, int h, float t);
    /** Wrong results out of `checked` values; -1 if the check itself could not run. */
    int64_t check(uint32_t seed, int64_t& checked);
private:
    std::vector<double> run(bool rt, int w, int h, int ms, std::vector<uint8_t>* out, float t0 = 0);
    std::unique_ptr<VkImpl> d; std::string err, name; bool rays = false;
};
uint32_t gpuCheckValue(uint32_t i, uint32_t seed, uint32_t rounds);
}
