/* A second Direct3D device for the tests: mg_d3d_second.h says what it is for. */
#include "mg_d3d_second.h"

#if defined(_WIN32)
#define COBJMACROS
#include <windows.h>
#include <d3d11.h>

#include <stdlib.h>
#include <string.h>

#include "../src/host/mg_host.h"

struct mg_d3d_second {
    ID3D11Device *device;
    ID3D11DeviceContext *context;
    void *texture, *handle, *mutex;
    ID3D11Texture2D *staging;
    int width, height;
};

mg_d3d_second *mg_d3d_second_open(int width, int height)
{
    mg_d3d_second *s = (mg_d3d_second *)calloc(1, sizeof(*s));
    D3D11_TEXTURE2D_DESC desc;
    if (!s) return NULL;
    s->width = width;
    s->height = height;
    if (SUCCEEDED(D3D11CreateDevice(NULL, D3D_DRIVER_TYPE_HARDWARE, NULL, D3D11_CREATE_DEVICE_BGRA_SUPPORT, NULL, 0, D3D11_SDK_VERSION, &s->device, NULL, &s->context)))
        s->texture = mg_host_d3d11_shared_texture(s->device, width, height, &s->handle, &s->mutex);
    memset(&desc, 0, sizeof(desc));
    desc.Width = (UINT)width;
    desc.Height = (UINT)height;
    desc.MipLevels = desc.ArraySize = desc.SampleDesc.Count = 1;
    desc.Format = DXGI_FORMAT_B8G8R8A8_UNORM;
    desc.Usage = D3D11_USAGE_STAGING;
    desc.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
    if (s->texture && SUCCEEDED(ID3D11Device_CreateTexture2D(s->device, &desc, NULL, &s->staging))) return s;
    mg_d3d_second_close(s);
    return NULL;
}

void *mg_d3d_second_handle(mg_d3d_second *s) { return s->handle; }

u32 mg_d3d_second_middle(mg_d3d_second *s)
{
    D3D11_MAPPED_SUBRESOURCE at;
    u32 mid = 0;
    if (!mg_host_keyed_mutex(s->mutex, true, 1000)) return 0;
    ID3D11DeviceContext_CopyResource(s->context, (ID3D11Resource *)s->staging, (ID3D11Resource *)s->texture);
    if (SUCCEEDED(ID3D11DeviceContext_Map(s->context, (ID3D11Resource *)s->staging, 0, D3D11_MAP_READ, 0, &at))) {
        memcpy(&mid, (const u8 *)at.pData + (size_t)(s->height / 2) * at.RowPitch + (size_t)(s->width / 2) * 4, 4);
        ID3D11DeviceContext_Unmap(s->context, (ID3D11Resource *)s->staging, 0);
    }
    mg_host_keyed_mutex(s->mutex, false, 0);
    return mid;
}

void mg_d3d_second_close(mg_d3d_second *s)
{
    if (!s) return;
    if (s->staging) ID3D11Texture2D_Release(s->staging);
    mg_host_d3d11_texture_free(s->texture, s->mutex);
    if (s->context) ID3D11DeviceContext_Release(s->context);
    if (s->device) ID3D11Device_Release(s->device);
    free(s);
}

#else

mg_d3d_second *mg_d3d_second_open(int width, int height) { (void)width; (void)height; return NULL; }
void *mg_d3d_second_handle(mg_d3d_second *s) { (void)s; return NULL; }
u32 mg_d3d_second_middle(mg_d3d_second *s) { (void)s; return 0; }
void mg_d3d_second_close(mg_d3d_second *s) { (void)s; }

#endif
