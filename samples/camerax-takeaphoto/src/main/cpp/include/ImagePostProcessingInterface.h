#ifndef __INCLUDE_IPP_INTERFACE_H__
#define __INCLUDE_IPP_INTERFACE_H__
#include "type_utils.h"

typedef struct
{
	int iISO;				 //ISO	
	int iNoiseLevel;		  //降噪级别 0-100 不设置会根据ISO进行调整
	int	iEELevel;			  //0 - 100边缘增强级别
	int iLightLevel;		  //提亮级别0-100
	float fSaturation;		  //0-5 1:不变   >1:提高饱和度 < 1&&>0: 降低饱和度 
	float fContrast;		  //0-5 1:不变 >1:提高对比度 < 1&&>0: 降低对比度
}SIPPParam;

#ifdef __cplusplus
	extern "C" {
#endif	
	public_api void* IPPInitByLicenseFile(const char* pLicenseFile);
	public_api void* IPPInitByLicenseContent(const char* pLicenseKey);
	public_api int   IPPSetParam(void* pHandle, SIPPParam param);
	public_api int   IPPProcess(void* pHandle, SutilsImginfo* pImgInfo);
	public_api int   IPPProcessJPG(void* pHandle, const char* pSrcImgPath, const char* pDstImgPath);
	public_api void  IPPUninit(void* pHandle);

#ifdef __cplusplus
	}
#endif

#endif
