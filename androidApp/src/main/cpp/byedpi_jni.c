// JNI glue for in-process ByeDPI SOCKS5 proxy inside NuvioMobile.
#include <errno.h>
#include <jni.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <getopt.h>
#include <unistd.h>

#include "byedpi/error.h"
#include "byedpi/params.h"

int main(int argc, char **argv);
extern int server_fd;

static struct params g_params_init;
__attribute__((constructor)) static void nuvio_save_initial_params(void) { g_params_init = params; }

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static int g_running = 0;

int __wrap_daemon(int nochdir, int noclose) {
    errno = EPERM;
    return -1;
}

JNIEXPORT jint JNICALL
Java_com_nuvio_app_core_network_dpi_ByeDpiNative_jniStartProxy(JNIEnv *env, jobject thiz, jobjectArray args) {
    pthread_mutex_lock(&g_lock);
    if (g_running) {
        pthread_mutex_unlock(&g_lock);
        return -2;
    }
    g_running = 1;
    server_fd = -1;
    params = g_params_init;
    optind = 1;
    optreset = 1;
    pthread_mutex_unlock(&g_lock);

    int argc = (*env)->GetArrayLength(env, args);
    char **argv = calloc((size_t)argc + 1, sizeof(char *));
    int result = -1;
    if (!argv) goto done;
    for (int i = 0; i < argc; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, args, i);
        const char *c = s ? (*env)->GetStringUTFChars(env, s, NULL) : NULL;
        if (c) {
            argv[i] = strdup(c);
            (*env)->ReleaseStringUTFChars(env, s, c);
        }
        if (s) (*env)->DeleteLocalRef(env, s);
        if (!argv[i]) goto cleanup;
    }
    result = main(argc, argv);
cleanup:
    for (int i = 0; i < argc; i++) free(argv[i]);
    free(argv);
done:
    pthread_mutex_lock(&g_lock);
    g_running = 0;
    pthread_mutex_unlock(&g_lock);
    return result;
}

JNIEXPORT jint JNICALL
Java_com_nuvio_app_core_network_dpi_ByeDpiNative_jniStopProxy(JNIEnv *env, jobject thiz) {
    pthread_mutex_lock(&g_lock);
    int r = (g_running && server_fd >= 0) ? shutdown(server_fd, SHUT_RDWR) : -1;
    pthread_mutex_unlock(&g_lock);
    return r;
}
