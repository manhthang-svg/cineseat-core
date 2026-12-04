package com.manhthang.cineseat.service;

import com.manhthang.cineseat.dto.response.DistrictResponse;
import com.manhthang.cineseat.dto.response.ProvinceResponse;
import com.manhthang.cineseat.dto.response.WardResponse;

import java.util.List;

public interface AddressService {
    List<ProvinceResponse> getProvinces();

    List<DistrictResponse> getDistrictsByProvince(String provinceCode);

    List<WardResponse> getWardsByDistrict(String districtCode);
}
