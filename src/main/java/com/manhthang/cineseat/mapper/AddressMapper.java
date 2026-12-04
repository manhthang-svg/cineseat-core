package com.manhthang.cineseat.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;
import com.manhthang.cineseat.dto.response.DistrictResponse;
import com.manhthang.cineseat.dto.response.ProvinceResponse;
import com.manhthang.cineseat.dto.response.WardResponse;
import com.manhthang.cineseat.entity.District;
import com.manhthang.cineseat.entity.Province;
import com.manhthang.cineseat.entity.Ward;

@Mapper(
        componentModel = "spring",
        unmappedTargetPolicy = ReportingPolicy.IGNORE
)
public interface AddressMapper {
    ProvinceResponse toProvinceResponse(Province province);

    @Mapping(target = "provinceCode", source = "province.code")
    DistrictResponse toDistrictResponse(District district);

    @Mapping(target = "districtCode", source = "district.code")
    WardResponse toWardResponse(Ward ward);
}
