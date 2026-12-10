package com.truholdem.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.truholdem.model.PlatformSetting;

@Repository
public interface PlatformSettingRepository extends JpaRepository<PlatformSetting, String> {
}
