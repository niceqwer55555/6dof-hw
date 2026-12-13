#include <jni.h>
#include <time.h>
#define XR_USE_PLATFORM_ANDROID
#define XR_USE_TIMESPEC
#include <openxr/openxr.h>
#include <openxr/openxr_platform.h>

#include <algorithm>
#include <array>
#include <chrono>
#include <cstring>
#include <iterator>
#include <sstream>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>

namespace {

void check(XrResult result, const char* operation) {
    if (XR_FAILED(result)) {
        throw std::runtime_error(std::string(operation) + " returned " + std::to_string(result));
    }
}

struct Session {
    XrInstance instance{XR_NULL_HANDLE};
    XrSession session{XR_NULL_HANDLE};
    XrSpace local{XR_NULL_HANDLE};
    XrSpace view{XR_NULL_HANDLE};
    XrSpace stage{XR_NULL_HANDLE};
    XrActionSet hands{XR_NULL_HANDLE};

    std::array<XrSpace, 4> poses{};

    ~Session() {
        for (auto pose : poses) if (pose != XR_NULL_HANDLE) xrDestroySpace(pose);
        if (stage != XR_NULL_HANDLE) xrDestroySpace(stage);
        if (view != XR_NULL_HANDLE) xrDestroySpace(view);
        if (local != XR_NULL_HANDLE) xrDestroySpace(local);
        if (session != XR_NULL_HANDLE) xrDestroySession(session);
        if (hands != XR_NULL_HANDLE) xrDestroyActionSet(hands);
        if (instance != XR_NULL_HANDLE) xrDestroyInstance(instance);
    }
};

template <typename Function>
Function resolve(XrInstance instance, const char* name) {
    PFN_xrVoidFunction address = nullptr;
    check(xrGetInstanceProcAddr(instance, name, &address), name);
    if (!address) throw std::runtime_error(std::string(name) + " is unavailable");
    return reinterpret_cast<Function>(address);
}

struct HandSample {
    unsigned mask{};
    float trigger{}, grip{}, x{}, y{};
};

struct HandActions {
    std::array<XrPath, 2> sides{};
    XrAction trigger{XR_NULL_HANDLE};
    XrAction squeeze{XR_NULL_HANDLE};
    XrAction stick{XR_NULL_HANDLE};

    static XrPath path(XrInstance instance, const char* value) {
        XrPath result{};
        check(xrStringToPath(instance, value, &result), "xrStringToPath");
        return result;
    }

    XrAction create(XrActionSet set, XrActionType type, const char* name) const {
        XrActionCreateInfo request{XR_TYPE_ACTION_CREATE_INFO};
        request.actionType = type;
        request.countSubactionPaths = static_cast<uint32_t>(sides.size());
        request.subactionPaths = sides.data();
        std::strcpy(request.actionName, name);
        std::strcpy(request.localizedActionName, name);
        XrAction action{};
        check(xrCreateAction(set, &request, &action), "xrCreateAction");
        return action;
    }

    XrResult attach(Session& state, bool generic) {
        XrActionSetCreateInfo request{XR_TYPE_ACTION_SET_CREATE_INFO};
        std::strcpy(request.actionSetName, "cv10_hands");
        std::strcpy(request.localizedActionSetName, "CV10 hands");
        check(xrCreateActionSet(state.instance, &request, &state.hands), "xrCreateActionSet");
        sides = {path(state.instance, "/user/hand/left"), path(state.instance, "/user/hand/right")};
        trigger = create(state.hands, XR_ACTION_TYPE_FLOAT_INPUT, "trigger");
        squeeze = create(state.hands, XR_ACTION_TYPE_FLOAT_INPUT, "squeeze");
        stick = create(state.hands, XR_ACTION_TYPE_VECTOR2F_INPUT, "thumbstick");
        auto wrist = create(state.hands, XR_ACTION_TYPE_POSE_INPUT, "wrist");
        auto aim = create(state.hands, XR_ACTION_TYPE_POSE_INPUT, "aim");
        const XrActionSuggestedBinding bindings[] = {
            {wrist, path(state.instance, "/user/hand/left/input/grip/pose")},
            {aim, path(state.instance, "/user/hand/left/input/aim/pose")},
            {wrist, path(state.instance, "/user/hand/right/input/grip/pose")},
            {aim, path(state.instance, "/user/hand/right/input/aim/pose")},
            {trigger, path(state.instance, "/user/hand/left/input/trigger/value")},
            {squeeze, path(state.instance, "/user/hand/left/input/squeeze/value")},
            {stick, path(state.instance, "/user/hand/left/input/thumbstick")},
            {trigger, path(state.instance, "/user/hand/right/input/trigger/value")},
            {squeeze, path(state.instance, "/user/hand/right/input/squeeze/value")},
            {stick, path(state.instance, "/user/hand/right/input/thumbstick")},
        };
        XrInteractionProfileSuggestedBinding suggested{XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING};
        suggested.interactionProfile = path(state.instance, generic ? "/interaction_profiles/khr/generic_controller"
                                                                  : "/interaction_profiles/oculus/touch_controller");
        suggested.countSuggestedBindings = static_cast<uint32_t>(std::size(bindings));
        suggested.suggestedBindings = bindings;
        const XrResult result = xrSuggestInteractionProfileBindings(state.instance, &suggested);
        if (XR_FAILED(result)) return result;
        XrSessionActionSetsAttachInfo attach{XR_TYPE_SESSION_ACTION_SETS_ATTACH_INFO};
        attach.countActionSets = 1;
        attach.actionSets = &state.hands;
        XrResult attached = xrAttachSessionActionSets(state.session, &attach);
        if (XR_FAILED(attached)) return attached;
        for (size_t i = 0; i < state.poses.size(); ++i) {
            XrActionSpaceCreateInfo info{XR_TYPE_ACTION_SPACE_CREATE_INFO};
            info.action = i % 2 ? aim : wrist;
            info.subactionPath = sides[i / 2];
            info.poseInActionSpace.orientation.w = 1;
            check(xrCreateActionSpace(state.session, &info, &state.poses[i]), "Create controller space");
        }
        return attached;
    }

    std::array<HandSample, 2> sample(const Session& state, XrTime time, std::ostream& csv, std::array<unsigned, 2>& active) const {
        std::array<HandSample, 2> hands{};
        const XrActiveActionSet set{state.hands, XR_NULL_PATH};
        XrActionsSyncInfo sync{XR_TYPE_ACTIONS_SYNC_INFO};
        sync.countActiveActionSets = 1;
        sync.activeActionSets = &set;
        if (xrSyncActions(state.session, &sync) != XR_SUCCESS) {
            csv << std::string(42, ',');
            return hands;
        }
        for (size_t side = 0; side < sides.size(); ++side) {
            XrActionStateGetInfo query{XR_TYPE_ACTION_STATE_GET_INFO};
            query.subactionPath = sides[side];
            XrActionStateFloat pull{XR_TYPE_ACTION_STATE_FLOAT}, grip{XR_TYPE_ACTION_STATE_FLOAT};
            XrActionStateVector2f axes{XR_TYPE_ACTION_STATE_VECTOR2F};
            query.action = trigger;
            check(xrGetActionStateFloat(state.session, &query, &pull), "Read OpenXR trigger");
            query.action = squeeze;
            check(xrGetActionStateFloat(state.session, &query, &grip), "Read OpenXR squeeze");
            query.action = stick;
            check(xrGetActionStateVector2f(state.session, &query, &axes), "Read OpenXR thumbstick");
            const unsigned mask = (pull.isActive ? 1u : 0u) | (grip.isActive ? 2u : 0u) | (axes.isActive ? 4u : 0u);
            if (mask != 0) active[side]++;
            hands[side] = {mask, pull.currentState, grip.currentState, axes.currentState.x, axes.currentState.y};
            const auto& value = hands[side];
            csv << ',' << value.mask << ',' << value.trigger << ',' << value.grip << ',' << value.x << ',' << value.y;
        }
        for (size_t i = 0; i < state.poses.size(); ++i) {
            XrSpaceLocation pose{XR_TYPE_SPACE_LOCATION};
            check(xrLocateSpace(state.poses[i], state.local, time, &pose), "Locate controller");
            auto flags = pose.locationFlags;
            const auto& p = pose.pose.position;
            const auto& q = pose.pose.orientation;
            csv << ',' << flags << ',' << p.x << ',' << p.y << ',' << p.z
                << ',' << q.x << ',' << q.y << ',' << q.z << ',' << q.w;
            constexpr auto valid = XR_SPACE_LOCATION_ORIENTATION_VALID_BIT | XR_SPACE_LOCATION_POSITION_VALID_BIT;
            if ((flags & valid) == valid) {
                hands[i / 2].mask |= (i % 2 ? 16u : 8u);
                if (flags & XR_SPACE_LOCATION_POSITION_TRACKED_BIT) hands[i / 2].mask |= 32u;
            }
        }
        return hands;
    }
};

std::vector<std::string> run(JNIEnv* env, jobject context, int seconds, bool generic, jobject inputs) {
    const jclass inputClass = env->GetObjectClass(inputs);
    const jmethodID onSample = env->GetMethodID(inputClass, "onSample", "(IFFFFIFFFF)V");
    env->DeleteLocalRef(inputClass);
    if (!onSample) return {};
    JavaVM* vm = nullptr;
    if (env->GetJavaVM(&vm) != JNI_OK) throw std::runtime_error("Could not get the Android Java VM");
    XrLoaderInitInfoAndroidKHR init{XR_TYPE_LOADER_INIT_INFO_ANDROID_KHR};
    init.applicationVM = vm;
    init.applicationContext = context;
    auto initialize = resolve<PFN_xrInitializeLoaderKHR>(XR_NULL_HANDLE, "xrInitializeLoaderKHR");
    check(initialize(reinterpret_cast<XrLoaderInitInfoBaseHeaderKHR*>(&init)), "xrInitializeLoaderKHR");

    std::vector<const char*> requested = {XR_KHR_ANDROID_CREATE_INSTANCE_EXTENSION_NAME,
        XR_MND_HEADLESS_EXTENSION_NAME, XR_KHR_CONVERT_TIMESPEC_TIME_EXTENSION_NAME};
    if (generic) requested.push_back("XR_KHR_generic_controller");
    uint32_t count = 0;
    check(xrEnumerateInstanceExtensionProperties(nullptr, 0, &count, nullptr), "Enumerate OpenXR extensions");
    std::vector<XrExtensionProperties> extensions(count, {XR_TYPE_EXTENSION_PROPERTIES});
    check(xrEnumerateInstanceExtensionProperties(nullptr, count, &count, extensions.data()), "Read OpenXR extensions");
    for (const char* name : requested) {
        if (std::none_of(extensions.cbegin(), extensions.cend(), [name](const auto& e) {
                return std::strcmp(name, e.extensionName) == 0;
            })) {
            throw std::runtime_error(std::string("The selected runtime does not expose ") + name);
        }
    }

    Session state;
    XrInstanceCreateInfoAndroidKHR android{XR_TYPE_INSTANCE_CREATE_INFO_ANDROID_KHR};
    android.applicationVM = vm;
    android.applicationActivity = context;
    XrInstanceCreateInfo create{XR_TYPE_INSTANCE_CREATE_INFO};
    create.next = &android;
    std::strcpy(create.applicationInfo.applicationName, "Parallax OpenXR pose check");
    create.applicationInfo.apiVersion = XR_MAKE_VERSION(1, 0, 0);
    create.enabledExtensionCount = static_cast<uint32_t>(std::size(requested));
    create.enabledExtensionNames = requested.data();
    check(xrCreateInstance(&create, &state.instance), "xrCreateInstance");
    XrInstanceProperties properties{XR_TYPE_INSTANCE_PROPERTIES};
    check(xrGetInstanceProperties(state.instance, &properties), "xrGetInstanceProperties");
    auto timeFromMonotonic = resolve<PFN_xrConvertTimespecTimeToTimeKHR>(
            state.instance, "xrConvertTimespecTimeToTimeKHR");

    XrSystemGetInfo systemInfo{XR_TYPE_SYSTEM_GET_INFO};
    systemInfo.formFactor = XR_FORM_FACTOR_HEAD_MOUNTED_DISPLAY;
    XrSystemId systemId = XR_NULL_SYSTEM_ID;
    check(xrGetSystem(state.instance, &systemInfo, &systemId), "xrGetSystem");
    XrSessionCreateInfo sessionInfo{XR_TYPE_SESSION_CREATE_INFO};
    sessionInfo.systemId = systemId;
    check(xrCreateSession(state.instance, &sessionInfo, &state.session), "xrCreateSession (headless)");
    HandActions handActions;
    const XrResult handBindings = handActions.attach(state, generic);

    XrReferenceSpaceCreateInfo reference{XR_TYPE_REFERENCE_SPACE_CREATE_INFO};
    reference.poseInReferenceSpace.orientation.w = 1;
    reference.referenceSpaceType = XR_REFERENCE_SPACE_TYPE_LOCAL;
    check(xrCreateReferenceSpace(state.session, &reference, &state.local), "Create LOCAL space");
    reference.referenceSpaceType = XR_REFERENCE_SPACE_TYPE_VIEW;
    check(xrCreateReferenceSpace(state.session, &reference, &state.view), "Create VIEW space");
    reference.referenceSpaceType = XR_REFERENCE_SPACE_TYPE_STAGE;
    if (XR_FAILED(xrCreateReferenceSpace(state.session, &reference, &state.stage))) state.stage = XR_NULL_HANDLE;

    using Clock = std::chrono::steady_clock;
    const auto startupDeadline = Clock::now() + std::chrono::seconds(6);
    bool ready = false;
    while (!ready && Clock::now() < startupDeadline) {
        XrEventDataBuffer event{XR_TYPE_EVENT_DATA_BUFFER};
        XrResult result = xrPollEvent(state.instance, &event);
        check(result, "xrPollEvent");
        if (result == XR_EVENT_UNAVAILABLE) {
            std::this_thread::sleep_for(std::chrono::milliseconds(10));
        } else if (event.type == XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED) {
            const auto* s = reinterpret_cast<const XrEventDataSessionStateChanged*>(&event);
            ready = s->state == XR_SESSION_STATE_READY;
            if (s->state == XR_SESSION_STATE_EXITING || s->state == XR_SESSION_STATE_LOSS_PENDING) {
                throw std::runtime_error("OpenXR session stopped during startup");
            }
        }
    }
    if (!ready) throw std::runtime_error("OpenXR session did not become ready");
    XrSessionBeginInfo begin{XR_TYPE_SESSION_BEGIN_INFO};
    begin.primaryViewConfigurationType = XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO;
    check(xrBeginSession(state.session, &begin), "xrBeginSession");

    int samples = 0, positioned = 0, oriented = 0;
    std::array<unsigned, 2> handReports{};
    std::ostringstream csv;
    csv << "monotonic_ns,xr_time_ns,flags,x_m,y_m,z_m,qx,qy,qz,qw,stage_flags,stage_x_m,stage_y_m,stage_z_m";
    if (XR_SUCCEEDED(handBindings)) {
        csv << ",left_active,left_trigger,left_squeeze,left_x,left_y,right_active,right_trigger,right_squeeze,right_x,right_y";
        for (auto name : {"left_grip", "left_aim", "right_grip", "right_aim"}) {
            for (auto field : {"flags", "x", "y", "z", "qx", "qy", "qz", "qw"}) csv << ',' << name << '_' << field;
        }
    }
    csv << '\n';
    auto nextUpdate = Clock::now();
    const auto deadline = nextUpdate + std::chrono::seconds(seconds);
    while (Clock::now() < deadline) {
        struct timespec monotonic{};
        if (clock_gettime(CLOCK_MONOTONIC, &monotonic) != 0) throw std::runtime_error("clock_gettime failed");
        XrTime time{};
        check(timeFromMonotonic(state.instance, &monotonic, &time), "Convert monotonic time");
        XrSpaceLocation location{XR_TYPE_SPACE_LOCATION};
        check(xrLocateSpace(state.view, state.local, time, &location), "xrLocateSpace VIEW in LOCAL");
        const auto& p = location.pose.position;
        const auto& q = location.pose.orientation;
        const auto flags = location.locationFlags;
        if ((flags & XR_SPACE_LOCATION_POSITION_TRACKED_BIT) != 0) positioned++;
        if ((flags & XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT) != 0) oriented++;
        samples++;
        csv << (monotonic.tv_sec * 1'000'000'000LL + monotonic.tv_nsec) << ',' << time << ',' << flags << ','
            << p.x << ',' << p.y << ',' << p.z << ',' << q.x << ',' << q.y << ',' << q.z << ',' << q.w;
        XrSpaceLocation floor{XR_TYPE_SPACE_LOCATION};
        if (state.stage != XR_NULL_HANDLE && XR_SUCCEEDED(xrLocateSpace(state.view, state.stage, time, &floor))) {
            csv << ',' << floor.locationFlags << ',' << floor.pose.position.x << ',' << floor.pose.position.y
                << ',' << floor.pose.position.z;
        } else {
            csv << ",,,,";
        }
        if (XR_SUCCEEDED(handBindings)) {
            const auto hands = handActions.sample(state, time, csv, handReports);
            const auto now = Clock::now();
            if (now >= nextUpdate) {
                const auto& l = hands[0];
                const auto& r = hands[1];
                env->CallVoidMethod(inputs, onSample, static_cast<jint>(l.mask), l.trigger, l.grip, l.x, l.y,
                                    static_cast<jint>(r.mask), r.trigger, r.grip, r.x, r.y);
                if (env->ExceptionCheck()) return {};
                nextUpdate = now + std::chrono::milliseconds(100);
            }
        }
        csv << '\n';
        std::this_thread::sleep_for(std::chrono::milliseconds(12));
    }
    std::ostringstream summary;
    summary << "OpenXR runtime: " << properties.runtimeName << "\nPosition tracked: " << positioned << '/' << samples
            << "\nOrientation tracked: " << oriented << '/' << samples;
    if (XR_SUCCEEDED(handBindings)) {
        summary << "\nActive controller input samples: L " << handReports[0] << " · R " << handReports[1];
    }
    if (XR_FAILED(handBindings)) {
        summary << "\nBinding error " << handBindings;
    } else {
        for (auto side : handActions.sides) {
            XrInteractionProfileState profile{XR_TYPE_INTERACTION_PROFILE_STATE};
            char name[XR_MAX_PATH_LENGTH]{};
            uint32_t length{};
            if (XR_SUCCEEDED(xrGetCurrentInteractionProfile(state.session, side, &profile)) &&
                profile.interactionProfile != XR_NULL_PATH &&
                XR_SUCCEEDED(xrPathToString(state.instance, profile.interactionProfile, sizeof(name), &length, name))) {
                summary << "\n" << name;
            }
        }
    }
    return {summary.str(), csv.str()};
}

} // namespace

extern "C" JNIEXPORT jobjectArray JNICALL
Java_dev_parallax_cv10_OpenXrCheck_collect(JNIEnv* env, jclass, jobject activity, jint seconds, jboolean generic, jobject inputs) {
    std::vector<std::string> values;
    try {
        values = run(env, activity, seconds, generic, inputs);
    } catch (const std::exception& err) {
        values = {err.what(), ""};
    }
    if (env->ExceptionCheck()) return nullptr;
    jclass type = env->FindClass("java/lang/String");
    jobjectArray result = env->NewObjectArray(2, type, nullptr);
    for (int i = 0; i < static_cast<int>(values.size()); i++) {
        jstring value = env->NewStringUTF(values[i].c_str());
        env->SetObjectArrayElement(result, i, value);
        env->DeleteLocalRef(value);
    }
    return result;
}
