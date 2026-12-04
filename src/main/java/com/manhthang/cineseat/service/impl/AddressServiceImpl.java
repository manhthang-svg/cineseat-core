package com.manhthang.cineseat.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.manhthang.cineseat.dto.response.DistrictResponse;
import com.manhthang.cineseat.dto.response.ProvinceResponse;
import com.manhthang.cineseat.dto.response.WardResponse;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.mapper.AddressMapper;
import com.manhthang.cineseat.repository.DistrictRepository;
import com.manhthang.cineseat.repository.ProvinceRepository;
import com.manhthang.cineseat.repository.WardRepository;
import com.manhthang.cineseat.service.AddressService;

import java.util.List;

@Service
@RequiredArgsConstructor
public class AddressServiceImpl implements AddressService {

    private final ProvinceRepository provinceRepository;
    private final DistrictRepository districtRepository;
    private final WardRepository wardRepository;
    private final AddressMapper addressMapper;

    @Override
    @Cacheable(value = "provinces",key = "'all'")
    @Transactional(readOnly = true)
    public List<ProvinceResponse> getProvinces() {
        return provinceRepository.findAllByOrderByNameAsc()
                .stream()
                .map(addressMapper::toProvinceResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = "districts", key = "#provinceCode")
    public List<DistrictResponse>  getDistrictsByProvince(String provinceCode) {
        if (!provinceRepository.existsById(provinceCode)) {
            throw new AppException(ErrorCode.PROVINCE_NOT_FOUND);
        }
        return districtRepository.findAllByProvinceCodeOrderByNameAsc(provinceCode)
                .stream()
                .map(addressMapper::toDistrictResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = "wards", key = "#districtCode")
    public List<WardResponse> getWardsByDistrict(String districtCode) {
        if (!districtRepository.existsById(districtCode)) {
            throw new AppException(ErrorCode.DISTRICT_NOT_FOUND);
        }
        return wardRepository.findAllByDistrictCodeOrderByNameAsc(districtCode)
                .stream()
                .map(addressMapper::toWardResponse)
                .toList();
    }
}
