#ifndef _INCLUDE_TYPE_UTILES_H__
#define _INCLUDE_TYPE_UTILES_H__
#include <stdlib.h>
#include <stdio.h>
#define safe_free(a) if(a){free(a);(a) = NULL;}
#define safe_delete(a) if(a){delete a;a = NULL;}
#define safe_close(a) if(a){fclose(a);a = NULL;}
//#define save_free(a) if(a){free(a);(a) = NULL;}
//#define save_delete(a) if(a){delete a;a = NULL;}
//#define save_close(a) if(a){fclose(a);a = NULL;}
#ifndef min
#define min(X,Y) ((X) < (Y) ? (X) : (Y))
#endif

#ifndef max
#define max(X,Y) ((X) < (Y) ? (Y) : (X))
#endif
typedef enum
{
	enum_utils_ret_ok = 0,
	enum_utils_ret_param_null,
	enum_utils_ret_param_exception,
	enum_utils_ret_openfile_failed,
	enum_utils_ret_malloc_failed,
	enum_utils_ret_license_file_error,
	enum_utils_ret_license_time_out,
	enum_utils_ret_license_device_unexist,
	enum_utils_ret_license_Algorithm_unRegister,
	enum_utils_ret_readfile_size_error,
	enum_utils_ret_not_doc,
	enum_utils_ret_decode_failed,
}eRetType;
typedef enum 
{
	UTILS_IMAGE_TYPE_YUV420 = 0,	//YUV420, YY...UU..VV..;
	UTILS_TYPE_NV21,
	UTILS_TYPE_NV12,        //NV12
	UTILS_TYPE_YUV444,     //YUV444, YY...UU..VV..;
	UTILS_TYPE_RGB24,				//RGB Image, B, G, R channels, unsigned char;
	UTILS_TYPE_ARGB,				//RGB32, B,G,R,A
	UTILS_TYPE_Y,				//single Y channel
	//SNIMAGE_TYPE_GREY
}SUtilsImageType;

typedef struct _tag_utils_IMAGEINFO
{
	unsigned int	format;		//SUtilsImageType
	unsigned int    width;      // image's width
	unsigned int    height;     // image's height
	unsigned char*	pPlane[4];  // pPlane[0]: Y    pPlane[1]: Cb      pPlane[2]: Cr 
	unsigned int    pPitch[4];  // pPitch[0]: Y pitch width    pPitch[1]: Cb pitch width     pPitch[2]: Cr pitch width 
	long   			lISO;
	float			fEV;
	int				iRotation;	//角度
	unsigned int   iAverageLight;//不需要设置
}SutilsImginfo;

typedef struct
{	
	int iWidth;
	int iHeight;
	int iZoomWidth;
	int iZoomHeight;
	int iCutLeftTopX;
	int iCutLeftTopY;	
}SRect;
typedef struct
{
	int x;
	int y;
	int w;
	int h;
}SUtilsRect;

typedef struct
{
	double x;
	double y;
}SCoordinateF;
typedef struct
{
	int x;
	int y;
}SCoordinate;
//#ifndef DEF_POINT
//#define DEF_POINT
//typedef SCoordinate Point;
//#endif 


typedef struct
{
	unsigned char R;
	unsigned char G;
	unsigned char B;
}SRGB;
#ifndef public_api
#ifdef  WIN32
#define public_api
#else
#define public_api __attribute__((visibility("default")))
#endif
#endif

#endif