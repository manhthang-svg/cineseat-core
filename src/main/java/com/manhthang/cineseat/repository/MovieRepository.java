package com.manhthang.cineseat.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import com.manhthang.cineseat.entity.Movie;
import com.manhthang.cineseat.enums.MovieStatus;

import java.util.Optional;

@Repository
public interface MovieRepository extends JpaRepository<Movie, Long> {
    Page<Movie> findByStatusAndDeletedFalseAndTitleContainingIgnoreCase(
            MovieStatus status,
            String title,
            Pageable pageable
    );

    Optional<Movie> findByIdAndDeletedFalse(Long id);

    boolean existsByIdAndDeletedFalse(Long id);

    boolean existsByTitleIgnoreCaseAndDeletedFalse(String title);

    boolean existsByTitleIgnoreCaseAndDeletedFalseAndIdNot(String title, Long id);
}
