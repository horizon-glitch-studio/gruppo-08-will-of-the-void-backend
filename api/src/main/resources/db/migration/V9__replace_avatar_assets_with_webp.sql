UPDATE avatar
SET image_url = CASE name
  WHEN 'avatar_01' THEN '/avatars/avatar-01'
  WHEN 'avatar_02' THEN '/avatars/avatar-02'
  WHEN 'avatar_03' THEN '/avatars/avatar-03'
  WHEN 'avatar_04' THEN '/avatars/avatar-04'
  WHEN 'avatar_05' THEN '/avatars/avatar-05'
  WHEN 'avatar_06' THEN '/avatars/avatar-06'
  WHEN 'avatar_07' THEN '/avatars/avatar-07'
  WHEN 'avatar_08' THEN '/avatars/avatar-08'
  WHEN 'avatar_09' THEN '/avatars/avatar-09'
  WHEN 'avatar_10' THEN '/avatars/avatar-10'
  WHEN 'avatar_11' THEN '/avatars/avatar-11'
  WHEN 'avatar_12' THEN '/avatars/avatar-12'
END
WHERE name IN (
  'avatar_01', 'avatar_02', 'avatar_03', 'avatar_04', 'avatar_05', 'avatar_06',
  'avatar_07', 'avatar_08', 'avatar_09', 'avatar_10', 'avatar_11', 'avatar_12'
);

INSERT INTO avatar (name, image_url, sort_order) VALUES
  ('avatar_13', '/avatars/avatar-13', 13),
  ('avatar_14', '/avatars/avatar-14', 14);
